package app.stillwater.source

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.Provenance
import app.stillwater.data.db.RemoteDao
import app.stillwater.data.db.RemoteFolderEntity
import app.stillwater.data.db.RemoteFileEntity
import app.stillwater.data.db.RemoteFileWithDetails
import app.stillwater.data.db.RemotePdfDetailsEntity
import app.stillwater.data.db.RemoteVideoDetailsEntity
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import app.stillwater.data.local.FolderSummary
import app.stillwater.ingest.IngestRequest
import app.stillwater.peer.PeerState
import app.stillwater.peer.protocol.FileDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerProtocol
import app.stillwater.versions.LocalVersions
import app.stillwater.versions.RemoteFileVersionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

object PeerLinks {
    /** Stable provenance for a local copy downloaded from a peer (no IPs persisted). */
    fun provenance(installId: String, videoId: String) = "${app.stillwater.ingest.PeerProvenance.SCHEME}$installId/$videoId"
}

/**
 * A peer's library, read-only. Its catalog is cached per-peer in remote_files for fast
 * browse/search; media is never copied here: playback streams from the peer's HTTP endpoint.
 * The catalog only refreshes while something is observing this source and the peer is online.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemotePeerSource(
    private val installId: String,
    private val peer: StateFlow<PeerState?>,
    private val dao: RemoteDao,
    private val http: OkHttpClient,
    scope: CoroutineScope,
    private val refreshIntervalMs: Long = 30_000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val playback: app.stillwater.playback.PlaybackStore? = null,
) : LibrarySource {
    private val states = playback?.states ?: kotlinx.coroutines.flow.flowOf(emptyMap())
    override val id: SourceId = SourceId.Peer(installId)
    override val provenance = Provenance.PEER
    override val readOnly = true

    private val onlineBase: Flow<String?> = peer.map { it?.takeIf { s -> s.online }?.baseUrl }.distinctUntilChanged()

    private val sync: SharedFlow<Unit> = onlineBase
        .flatMapLatest { base ->
            if (base == null) emptyFlow() else flow {
                while (true) {
                    runCatching { refresh(base) }
                    emit(Unit)
                    delay(refreshIntervalMs)
                }
            }
        }
        .shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1)

    private fun <T> Flow<T>.keepingSynced(): Flow<T> = channelFlow {
        launch { sync.collect {} }
        collect { send(it) }
    }

    internal fun versionCatalogReady(): Flow<Unit> = onlineBase.flatMapLatest { base ->
        if (base == null) flow { emit(Unit) } else sync
    }

    internal suspend fun versionInk(fileId: String, versionId: String): ByteArray = withContext(Dispatchers.IO) {
        val base = peer.value?.takeIf { it.online }?.baseUrl ?: throw IOException("This device is offline")
        val url = base.toHttpUrl().newBuilder().addPathSegments("api/v1/files").addPathSegment(fileId)
            .addPathSegment("versions").addPathSegment(versionId).addPathSegment("ink").build()
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Device responded ${response.code}")
            val input = response.body.source()
            if (input.request(MAX_INK_BYTES + 1)) throw IOException("Ink layer is too large")
            input.readByteArray()
        }
    }

    /** Fetches the peer's catalog and atomically replaces the cached rows. */
    suspend fun refresh(baseUrl: String) = withContext(Dispatchers.IO) {
        val dto = http.newCall(Request.Builder().url(baseUrl + PeerProtocol.PATH_LIBRARY).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Peer responded ${r.code}")
            PeerProtocol.json.decodeFromString(LibraryDto.serializer(), r.body.string())
        }
        if (dto.installId != installId) throw IOException("Unexpected device at $baseUrl")
        val c = dto.toCatalog(installId, clock())
        dao.replaceCatalog(installId, c.folders, c.files, c.videoDetails, c.pdfDetails, c.versions)
        typedCatalog = c.typed
    }

    /**
     * Whether the peer's last catalog was the typed one (so it serves the `/files` routes); null
     * until it has been fetched in this process. Only decides which URL a video downloads from.
     */
    @Volatile private var typedCatalog: Boolean? = null

    override fun folders(): Flow<FolderOverview> = combine(
        dao.observeFolders(installId), dao.observeFiles(installId, true, null, ""), onlineBase,
    ) { folders, videos, base ->
        if (base == null) return@combine FolderOverview(0, 0, emptyList())
        val counts = videos.groupingBy { it.file.folderId }.eachCount()
        FolderOverview(
            total = videos.size,
            unsorted = counts[null] ?: 0,
            folders = folders.map { FolderSummary(it.remoteId, it.name, counts[it.remoteId] ?: 0) },
        )
    }.keepingSynced()

    override fun files(filter: FolderFilter, query: String): Flow<List<FileCard>> {
        val (all, folderId) = when (filter) {
            FolderFilter.All -> true to null
            FolderFilter.Unsorted -> false to null
            is FolderFilter.InFolder -> false to filter.id
            // Favourites and tags belong to this device's library only.
            FolderFilter.Favorites, is FolderFilter.Tagged -> return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        val q = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return combine(dao.observeFiles(installId, all, folderId, q), onlineBase, states) { rows, base, st ->
            // Offline peers show nothing: their content can't be streamed, and is never copied here.
            if (base == null) emptyList() else rows.map { it.toCard(base, st) }
        }.keepingSynced()
    }

    override fun file(id: String): Flow<FileDetail?> = combine(
        dao.observeFile(installId, id), dao.observeFolders(installId), onlineBase, states,
    ) { v, folders, base, st ->
        v?.let {
            FileDetail(
                card = it.toCard(base, st),
                provenance = Provenance.PEER,
                folderId = it.file.folderId,
                folderName = folders.firstOrNull { f -> f.remoteId == it.file.folderId }?.name,
                sourceUrl = null,
                addedAt = it.file.addedAt,
                width = it.video?.width,
                height = it.video?.height,
                mimeType = it.file.mimeType,
            )
        }
    }

    /** A live HTTP stream URL on the peer; ExoPlayer seeks with range requests. */
    override suspend fun open(id: String): OpenTarget? {
        val base = peer.value?.takeIf { it.online }?.baseUrl ?: return null
        val row = dao.file(installId, id) ?: return null
        val v = row.file
        return when (v.kind) {
            FileKind.VIDEO -> {
                val subs = row.video?.subtitleLangs.orEmpty().split(',').filter { it.isNotBlank() }.associateWith { base + PeerProtocol.subtitlePath(id, it) }
                OpenTarget.Video(base + PeerProtocol.streamPath(id), v.mimeType, v.title, subs)
            }
            FileKind.PDF -> {
                val lastPage = playback?.get(app.stillwater.playback.PlaybackKeys.peer(installId, id))?.positionMs?.toInt() ?: 0
                OpenTarget.Pdf(base + PeerProtocol.fileStreamPath(id), v.title, lastPage = lastPage.coerceAtLeast(0), isRemote = true)
            }
            FileKind.MARKDOWN -> OpenTarget.Markdown(base + PeerProtocol.fileStreamPath(id), v.title, isRemote = true, shareUri = null)
            FileKind.OTHER -> OpenTarget.DownloadOnly
        }
    }

    /**
     * The explicit "Download to this device" request for [id]: the shared pipeline fetches it from
     * the `/files` route (an older peer's videos from `/videos`), recording a stable provenance
     * and the kind the peer reported. Null while the peer is offline or the file is unknown.
     */
    override suspend fun downloadRequest(id: String): IngestRequest.Link? {
        val base = peer.value?.takeIf { it.online }?.baseUrl ?: return null
        val row = dao.file(installId, id)?.file ?: return null
        val path = if (row.kind == FileKind.VIDEO && typedCatalog != true) PeerProtocol.streamPath(id) else PeerProtocol.fileStreamPath(id)
        return IngestRequest.Link(
            url = base + path, title = row.title,
            provenanceUrl = PeerLinks.provenance(installId, id), expectedKind = row.kind,
        )
    }

    /** Videos keep the route every Stillwater version serves; other kinds only exist on `/files`. */
    private fun thumbnailPath(kind: FileKind, id: String) =
        if (kind == FileKind.VIDEO) PeerProtocol.thumbnailPath(id) else PeerProtocol.fileThumbnailPath(id)

    private companion object {
        const val MAX_INK_BYTES = 64L * 1024 * 1024
    }

    private fun RemoteFileWithDetails.toCard(base: String?, st: Map<String, app.stillwater.playback.PlaybackState>): FileCard {
        val f = file
        val remoteId = f.remoteId
        val ps = st[app.stillwater.playback.PlaybackKeys.peer(installId, remoteId)]
        return FileCard(
            sourceId = id,
            id = remoteId,
            title = f.title,
            kind = f.kind,
            durationMs = video?.durationMs,
            thumbnail = if (f.hasThumbnail && base != null) base + thumbnailPath(f.kind, remoteId) else null,
            sizeBytes = f.sizeBytes,
            addedAt = f.addedAt,
            watchFraction = ps?.fraction,
            watched = ps?.watched == true,
            lastPlayedAt = ps?.updatedAt,
            resumable = app.stillwater.playback.ResumePolicy.inProgress(ps),
            pageCount = pdf?.pageCount,
            extension = fileExtension(f.title),
            versionCount = versionCount,
        )
    }
}

/** A peer's catalog as rows for [RemoteDao.replaceCatalog]. [typed]: it came from [LibraryDto.files]. */
internal data class RemoteCatalog(
    val typed: Boolean,
    val folders: List<RemoteFolderEntity>,
    val files: List<RemoteFileEntity>,
    val videoDetails: List<RemoteVideoDetailsEntity>,
    val pdfDetails: List<RemotePdfDetailsEntity>,
    val versions: List<RemoteFileVersionEntity>,
)

/**
 * Reads [LibraryDto.files] when the peer sent any, else its [LibraryDto.videos] (an older peer,
 * or one with no files at all), never both. Kind names this version doesn't know become OTHER.
 */
internal fun LibraryDto.toCatalog(peerId: String, now: Long): RemoteCatalog {
    val typed = files.isNotEmpty()
    val entries = if (typed) files else videos.map {
        FileDto(
            id = it.id, title = it.title, kind = FileKind.VIDEO.name, folderId = it.folderId, sizeBytes = it.sizeBytes,
            mimeType = it.mimeType, addedAt = it.addedAt, hasThumbnail = it.hasThumbnail,
            durationMs = it.durationMs, width = it.width, height = it.height, subtitles = it.subtitles,
        )
    }
    val kinds = entries.map { e -> FileKind.entries.firstOrNull { it.name == e.kind } ?: FileKind.OTHER }
    val rows = entries.zip(kinds)
    return RemoteCatalog(
        typed = typed,
        folders = folders.map { RemoteFolderEntity(peerId, it.id, it.name) },
        files = rows.map { (e, kind) ->
            RemoteFileEntity(
                peerId = peerId, remoteId = e.id, title = e.title, folderId = e.folderId, sizeBytes = e.sizeBytes,
                mimeType = e.mimeType, addedAt = e.addedAt, hasThumbnail = e.hasThumbnail, syncedAt = now, kind = kind, sha256 = e.sha256,
            )
        },
        videoDetails = rows.filter { it.second == FileKind.VIDEO }.map { (e, _) ->
            RemoteVideoDetailsEntity(peerId, e.id, e.durationMs, e.width, e.height, subtitleLangs = e.subtitles.joinToString(","))
        },
        pdfDetails = rows.filter { it.second == FileKind.PDF }.map { (e, _) -> RemotePdfDetailsEntity(peerId, e.id, e.pageCount) },
        versions = entries.flatMap { file ->
            file.versions.filter { it.kind in LocalVersions.KINDS }.map { version ->
                RemoteFileVersionEntity(peerId, file.id, version.id, version.parentId, version.parentPeerId,
                    version.name, version.deviceName, version.createdAt)
            }
        }.distinctBy { it.versionId },
    )
}
