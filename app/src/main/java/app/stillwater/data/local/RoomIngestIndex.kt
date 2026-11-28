package app.stillwater.data.local

import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.data.db.LocalVideoDao
import app.stillwater.data.db.LocalVideoEntity
import app.stillwater.ingest.IngestIndex
import app.stillwater.ingest.IngestResult
import app.stillwater.ingest.PendingVideo

/** Room-backed implementation of the ingestion pipeline's persistence port. */
class RoomIngestIndex(private val dao: LocalVideoDao) : IngestIndex {

    override suspend fun insertPending(video: PendingVideo) = dao.insert(
        LocalVideoEntity(
            id = video.id, title = video.title, titleIsExplicit = video.titleIsExplicit,
            origin = video.origin, storageMode = video.storageMode, input = video.input,
            sourceUrl = video.sourceUrl, location = null, folderId = video.folderId,
            durationMs = null, sizeBytes = null, mimeType = null, width = null, height = null,
            thumbnailPath = null, addedAt = video.addedAt, status = IngestStatus.PENDING,
            progress = null, error = null, downloadQuality = video.quality,
        ),
    )

    override suspend fun loadPending(id: String): PendingVideo? = dao.get(id)?.let {
        PendingVideo(
            id = it.id, title = it.title, titleIsExplicit = it.titleIsExplicit, origin = it.origin,
            storageMode = it.storageMode, input = it.input, sourceUrl = it.sourceUrl,
            folderId = it.folderId, addedAt = it.addedAt, quality = it.downloadQuality,
        )
    }

    override suspend fun setStatus(id: String, status: IngestStatus, progress: Float?) =
        dao.setStatus(id, status, progress)

    override suspend fun markReady(id: String, result: IngestResult) = dao.markReady(
        id = id, title = result.title, location = result.location.encode(), sourceUrl = result.sourceUrl,
        durationMs = result.durationMs, sizeBytes = result.sizeBytes, mimeType = result.mimeType,
        width = result.width, height = result.height, thumbnailPath = result.thumbnailPath, pageUrl = result.pageUrl,
    )

    override suspend fun markFailed(id: String, message: String) = dao.markFailed(id, message)

    override suspend fun status(id: String): IngestStatus? = dao.get(id)?.status
}

fun MediaLocation.encode(): String = when (this) {
    is MediaLocation.Managed -> relativePath
    is MediaLocation.Reference -> uri
}
