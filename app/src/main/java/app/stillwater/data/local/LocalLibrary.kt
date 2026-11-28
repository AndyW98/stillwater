package app.stillwater.data.local

import androidx.room.withTransaction
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.FolderEntity
import app.stillwater.data.db.LocalVideoEntity
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.ingest.IngestPipeline
import app.stillwater.ingest.IngestRequest
import app.stillwater.ingest.MediaProber
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.File

/** A video in THIS device's library. Never used for content that lives on a peer. */
data class LocalVideo(
    val id: String,
    val title: String,
    val origin: Origin,
    val storageMode: StorageMode,
    val sourceUrl: String?,
    val location: MediaLocation?,
    val folderId: Long?,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val thumbnailPath: String?,
    val addedAt: Long,
    val status: IngestStatus,
    val progress: Float?,
    val error: String?,
    val favorite: Boolean = false,
)

sealed interface FolderFilter {
    data object All : FolderFilter
    data object Unsorted : FolderFilter
    data class InFolder(val id: Long) : FolderFilter
}

data class FolderSummary(val id: Long, val name: String, val videoCount: Int)
data class FolderOverview(val total: Int, val unsorted: Int, val folders: List<FolderSummary>)

class FolderNameException(message: String) : IllegalArgumentException(message)

interface IngestScheduler {
    /** [needsNetwork]: true for downloads (subject to the Wi-Fi-only setting), false for local copies. */
    fun enqueue(videoId: String, needsNetwork: Boolean = true)
    fun cancel(videoId: String)
}

/**
 * Facade over this device's library: ingest entry point, browsing/search over the Room index,
 * and folder organization (DB is the source of truth; managed files are moved to follow it).
 */
class LocalLibrary(
    private val db: StillwaterDatabase,
    private val storage: LibraryStorage,
    private val pipeline: IngestPipeline,
    private val scheduler: IngestScheduler,
    private val prober: MediaProber,
    /** Called when the last row referencing a user-owned content URI is deleted. */
    private val releaseReference: (String) -> Unit = {},
    /** Extra cleanup when a video is deleted (e.g. its saved playback position). */
    private val onVideoDeleted: suspend (String) -> Unit = {},
) {
    private val videos = db.localVideos()
    private val folders = db.folders()

    // ---- ingest ----

    /** Single entry point for both link paste and file pick. Returns the new video id. */
    suspend fun ingest(request: IngestRequest): String =
        pipeline.submit(request).also { scheduler.enqueue(it, needsNetwork = request is IngestRequest.Link) }

    private suspend fun schedule(id: String) {
        val v = videos.get(id) ?: return
        scheduler.enqueue(id, needsNetwork = v.origin == Origin.REMOTE_LINK)
    }

    suspend fun retry(id: String) {
        val v = videos.get(id) ?: return
        if (v.status == IngestStatus.FAILED) {
            videos.setStatus(id, IngestStatus.PENDING, null)
            schedule(id)
        }
    }

    /** The download queue: everything not yet ready, oldest first. */
    fun downloads(): Flow<List<LocalVideo>> = videos.observeNotReady().map { l -> l.map { it.toDomain() } }

    /** Stops an in-progress or queued item, keeping any partial download. */
    suspend fun pause(id: String) {
        val v = videos.get(id) ?: return
        if (v.status == IngestStatus.READY || v.status == IngestStatus.FAILED) return
        videos.setStatus(id, IngestStatus.PAUSED, v.progress)
        scheduler.cancel(id)
    }

    suspend fun resume(id: String) {
        val v = videos.get(id) ?: return
        if (v.status != IngestStatus.PAUSED) return
        videos.setStatus(id, IngestStatus.PENDING, v.progress)
        schedule(id)
    }

    suspend fun retryAllFailed() = videos.failedIds().forEach { retry(it) }
    suspend fun clearFailed() = videos.failedIds().forEach { deleteVideo(it) }

    /** Re-queues rows left unfinished by process death (WorkManager normally resumes them itself). */
    suspend fun resumeUnfinished() = videos.unfinished().forEach { schedule(it.id) }

    // ---- browse ----

    fun videos(filter: FolderFilter, query: String = ""): Flow<List<LocalVideo>> {
        val (all, folderId) = when (filter) {
            FolderFilter.All -> true to null
            FolderFilter.Unsorted -> false to null
            is FolderFilter.InFolder -> false to filter.id
        }
        return videos.observeList(all, folderId, escapeLike(query.trim())).map { list -> list.map { it.toDomain() } }
    }

    fun video(id: String): Flow<LocalVideo?> = videos.observe(id).map { it?.toDomain() }

    suspend fun get(id: String): LocalVideo? = videos.get(id)?.toDomain()

    /** The local copy (if any) that was ingested from [sourceUrl], e.g. a peer download. */
    fun copyOf(sourceUrl: String): Flow<LocalVideo?> = videos.observeBySourceUrl(sourceUrl).map { it?.toDomain() }

    suspend fun allReady(): List<LocalVideo> = videos.allReady().map { it.toDomain() }

    fun folderOverview(): Flow<FolderOverview> = combine(
        folders.observeTotalCount(), folders.observeUnsortedCount(), folders.observeWithCounts(),
    ) { total, unsorted, list ->
        FolderOverview(total, unsorted, list.map { FolderSummary(it.id, it.name, it.videoCount) })
    }

    /** Absolute file or content URI the player / LAN server can open. */
    fun mediaFileOrUri(video: LocalVideo): Pair<File?, String?> = when (val loc = video.location) {
        is MediaLocation.Managed -> storage.resolve(loc.relativePath) to null
        is MediaLocation.Reference -> null to loc.uri
        null -> null to null
    }

    fun subtitles(videoId: String): Map<String, File> = storage.subtitles(videoId)

    fun thumbnailFile(video: LocalVideo): File? =
        video.thumbnailPath?.let { runCatching { storage.resolve(it) }.getOrNull() }?.takeIf { it.exists() }

    // ---- folders ----

    suspend fun createFolder(name: String): Long {
        val clean = validateName(name)
        return folders.insert(FolderEntity(name = clean, createdAt = System.currentTimeMillis()))
    }

    suspend fun renameFolder(id: Long, name: String) {
        folders.rename(id, validateName(name, exceptId = id))
    }

    /** Deletes the folder; its videos are kept and moved to Unsorted. */
    suspend fun deleteFolder(id: Long) {
        for (v in videos.inFolder(id)) moveVideo(v.id, null)
        folders.delete(id)
    }

    suspend fun moveVideo(id: String, folderId: Long?) {
        val v = videos.get(id) ?: return
        if (v.folderId == folderId) return
        if (folderId != null) requireNotNull(folders.get(folderId)) { "Folder no longer exists" }
        val newLocation = if (v.storageMode == StorageMode.MANAGED && v.location != null) {
            storage.moveToFolder(v.location, folderId)
        } else {
            v.location
        }
        db.withTransaction { videos.moveTo(id, folderId, newLocation) }
    }

    suspend fun setFavorite(id: String, favorite: Boolean) = videos.setFavorite(id, favorite)

    suspend fun renameVideo(id: String, title: String) {
        val t = title.trim()
        require(t.isNotEmpty()) { "Title can't be empty" }
        videos.rename(id, t)
    }

    // ---- maintenance ----

    /** Removes the index row; deletes bytes the library owns but never a referenced user file. */
    suspend fun deleteVideo(id: String) {
        scheduler.cancel(id)
        val v = videos.get(id) ?: return
        videos.delete(id)
        runCatching { onVideoDeleted(id) }
        storage.deleteTemp(id)
        v.thumbnailPath?.let(storage::delete)
        storage.deleteSubtitles(id)
        when (v.storageMode) {
            StorageMode.MANAGED -> {
                v.location?.let(storage::delete)
                storage.deleteManaged(id, v.folderId)
            }
            StorageMode.REFERENCE -> v.location?.let { loc ->
                if (videos.countWithLocation(loc) == 0) releaseReference(loc)
            }
        }
    }

    /** Re-reads duration/dimensions and regenerates the thumbnail from the stored media. */
    suspend fun reindex(id: String) {
        val v = videos.get(id)?.toDomain() ?: return
        val loc = v.location ?: return
        val thumb = storage.thumbnailFile(id)
        val probe = prober.probe(loc, thumb)
        val size = (loc as? MediaLocation.Managed)?.let { storage.resolve(it.relativePath).length() }
        videos.updateProbe(
            id, probe.durationMs?.takeIf { it > 0 }, probe.width, probe.height,
            if (probe.wroteThumbnail) storage.relativize(thumb) else v.thumbnailPath, size,
        )
    }

    private suspend fun validateName(name: String, exceptId: Long = -1): String {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) throw FolderNameException("Folder name can't be empty")
        if (clean.length > 64) throw FolderNameException("Folder name is too long")
        if (folders.countNamed(clean, exceptId) > 0) throw FolderNameException("A folder named \"$clean\" already exists")
        return clean
    }

    private fun escapeLike(q: String) = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

internal fun LocalVideoEntity.toDomain() = LocalVideo(
    id = id, title = title, origin = origin, storageMode = storageMode, sourceUrl = sourceUrl,
    location = location?.let { if (storageMode == StorageMode.MANAGED) MediaLocation.Managed(it) else MediaLocation.Reference(it) },
    folderId = folderId, durationMs = durationMs, sizeBytes = sizeBytes, mimeType = mimeType,
    width = width, height = height, thumbnailPath = thumbnailPath, addedAt = addedAt,
    status = status, progress = progress, error = error, favorite = favorite,
)
