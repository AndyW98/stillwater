package app.stillwater.data.local

import androidx.room.withTransaction
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.data.db.VideoDetailsEntity
import app.stillwater.ingest.IngestIndex
import app.stillwater.ingest.IngestResult
import app.stillwater.ingest.PendingVideo

/** Room-backed implementation of the ingestion pipeline's persistence port. */
class RoomIngestIndex(private val db: StillwaterDatabase) : IngestIndex {
    private val files = db.localFiles()
    private val details = db.details()

    override suspend fun insertPending(video: PendingVideo) = db.withTransaction {
        files.insert(
            LocalFileEntity(
                id = video.id, title = video.title, titleIsExplicit = video.titleIsExplicit,
                origin = video.origin, storageMode = video.storageMode, input = video.input,
                sourceUrl = video.sourceUrl, location = null, folderId = video.folderId,
                sizeBytes = null, mimeType = null, thumbnailPath = null, addedAt = video.addedAt,
                status = IngestStatus.PENDING, progress = null, error = null, downloadQuality = video.quality,
                kind = FileKind.VIDEO,
            ),
        )
        details.upsertVideo(VideoDetailsEntity(video.id, durationMs = null, width = null, height = null))
    }

    override suspend fun loadPending(id: String): PendingVideo? = files.get(id)?.file?.let {
        PendingVideo(
            id = it.id, title = it.title, titleIsExplicit = it.titleIsExplicit, origin = it.origin,
            storageMode = it.storageMode, input = it.input, sourceUrl = it.sourceUrl,
            folderId = it.folderId, addedAt = it.addedAt, quality = it.downloadQuality,
        )
    }

    override suspend fun setStatus(id: String, status: IngestStatus, progress: Float?) =
        files.setStatus(id, status, progress)

    override suspend fun markReady(id: String, result: IngestResult) = db.withTransaction {
        val updated = files.markReady(
            id = id, title = result.title, location = result.location.encode(), sourceUrl = result.sourceUrl,
            sizeBytes = result.sizeBytes, mimeType = result.mimeType, thumbnailPath = result.thumbnailPath, pageUrl = result.pageUrl,
        )
        // Deleted while ingesting: nothing to attach details to (the FK would reject them).
        if (updated > 0) details.upsertVideo(VideoDetailsEntity(id, result.durationMs, result.width, result.height))
    }

    override suspend fun markFailed(id: String, message: String) = files.markFailed(id, message)

    override suspend fun status(id: String): IngestStatus? = files.get(id)?.file?.status
}

fun MediaLocation.encode(): String = when (this) {
    is MediaLocation.Managed -> relativePath
    is MediaLocation.Reference -> uri
}
