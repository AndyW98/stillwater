package app.stillwater.source

import android.net.Uri
import app.stillwater.core.model.Provenance
import app.stillwater.core.model.StorageMode
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.LocalVideo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class LocalLibrarySource(private val library: LocalLibrary) : LibrarySource {
    override val id = SourceId.ThisDevice
    override val provenance = Provenance.LOCAL
    override val readOnly = false

    override fun folders(): Flow<FolderOverview> = library.folderOverview()

    override fun videos(filter: FolderFilter, query: String): Flow<List<VideoCard>> =
        library.videos(filter, query).map { list -> list.map { it.toCard() } }

    override fun video(videoId: String): Flow<VideoDetail?> =
        combine(library.video(videoId), library.folderOverview()) { v, folders ->
            v?.let {
                VideoDetail(
                    card = it.toCard(),
                    provenance = Provenance.LOCAL,
                    folderId = it.folderId,
                    folderName = folders.folders.firstOrNull { f -> f.id == it.folderId }?.name,
                    sourceUrl = it.sourceUrl,
                    addedAt = it.addedAt,
                    width = it.width,
                    height = it.height,
                    mimeType = it.mimeType,
                    isReference = it.storageMode == StorageMode.REFERENCE,
                )
            }
        }

    override suspend fun playback(videoId: String): Playback? {
        val v = library.get(videoId) ?: return null
        val (file, uri) = library.mediaFileOrUri(v)
        val playUri = file?.let { Uri.fromFile(it).toString() } ?: uri ?: return null
        return Playback(playUri, v.mimeType, v.title)
    }

    private fun LocalVideo.toCard() = VideoCard(
        sourceId = SourceId.ThisDevice,
        id = id,
        title = title,
        durationMs = durationMs,
        thumbnail = library.thumbnailFile(this),
        sizeBytes = sizeBytes,
        status = status,
        progress = progress,
        error = error,
    )
}
