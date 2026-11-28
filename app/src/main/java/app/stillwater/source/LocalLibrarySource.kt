package app.stillwater.source

import android.net.Uri
import app.stillwater.core.model.Provenance
import app.stillwater.core.model.StorageMode
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.LocalFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class LocalLibrarySource(
    private val library: LocalLibrary,
    private val playback: app.stillwater.playback.PlaybackStore? = null,
) : LibrarySource {
    private val states = playback?.states ?: kotlinx.coroutines.flow.flowOf(emptyMap())
    override val id = SourceId.ThisDevice
    override val provenance = Provenance.LOCAL
    override val readOnly = false

    override fun folders(): Flow<FolderOverview> = library.folderOverview()

    override fun videos(filter: FolderFilter, query: String): Flow<List<VideoCard>> =
        combine(library.videos(filter, query), states) { list, st -> list.map { it.toCard(st) } }

    override fun video(videoId: String): Flow<VideoDetail?> =
        combine(library.video(videoId), library.folderOverview(), states) { v, folders, st ->
            v?.let {
                VideoDetail(
                    card = it.toCard(st),
                    provenance = Provenance.LOCAL,
                    folderId = it.folderId,
                    folderName = folders.folders.firstOrNull { f -> f.id == it.folderId }?.name,
                    sourceUrl = it.sourceUrl,
                    addedAt = it.addedAt,
                    width = it.video?.width,
                    height = it.video?.height,
                    mimeType = it.mimeType,
                    isReference = it.storageMode == StorageMode.REFERENCE,
                )
            }
        }

    override suspend fun playback(videoId: String): Playback? {
        val v = library.get(videoId) ?: return null
        val (file, uri) = library.mediaFileOrUri(v)
        val playUri = file?.let { Uri.fromFile(it).toString() } ?: uri ?: return null
        val subs = library.subtitles(videoId).mapValues { (_, f) -> Uri.fromFile(f).toString() }
        return Playback(playUri, v.mimeType, v.title, subs)
    }

    private fun LocalFile.toCard(st: Map<String, app.stillwater.playback.PlaybackState>) =
        st[app.stillwater.playback.PlaybackKeys.local(id)].let { ps -> VideoCard(
        sourceId = SourceId.ThisDevice,
        id = id,
        title = title,
        durationMs = video?.durationMs,
        thumbnail = library.thumbnailFile(this),
        sizeBytes = sizeBytes,
        status = status,
        progress = progress,
        error = error,
        addedAt = addedAt,
        watchFraction = ps?.fraction,
        watched = ps?.watched == true,
        lastPlayedAt = ps?.updatedAt,
        resumable = app.stillwater.playback.ResumePolicy.inProgress(ps),
        favorite = favorite,
    ) }
}
