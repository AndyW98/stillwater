package app.stillwater.ingest

import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import java.io.File

/** A row as first written by the pipeline, before any bytes are acquired. */
data class PendingVideo(
    val id: String,
    val title: String,
    val titleIsExplicit: Boolean,
    val origin: Origin,
    val storageMode: StorageMode,
    val input: String,
    val sourceUrl: String?,
    val folderId: Long?,
    val addedAt: Long,
    val quality: String? = null,
)

data class IngestResult(
    val title: String,
    val location: MediaLocation,
    val sourceUrl: String?,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val thumbnailPath: String?,
    val pageUrl: String? = null,
)

/** The persistence port the pipeline writes through (implemented by the Room index). */
interface IngestIndex {
    suspend fun insertPending(video: PendingVideo)
    suspend fun loadPending(id: String): PendingVideo?
    suspend fun setStatus(id: String, status: IngestStatus, progress: Float? = null)
    suspend fun markReady(id: String, result: IngestResult)
    suspend fun markFailed(id: String, message: String)
    suspend fun status(id: String): IngestStatus?
}

data class AcquireJob(
    val videoId: String,
    val input: String,
    val storageMode: StorageMode,
    val folderId: Long?,
    val quality: String? = null,
    /** Subtitle languages to fetch when the source offers them. */
    val subtitleLangs: List<String> = emptyList(),
)

data class Acquired(
    val location: MediaLocation,
    val sizeBytes: Long?,
    val mimeType: String?,
    /** Title discovered while acquiring (page title, file display name). */
    val titleHint: String?,
    /** The URL the bytes actually came from, when it differs from the input. */
    val resolvedUrl: String? = null,
    /** True if the acquirer already wrote the thumbnail (e.g. the site's own artwork). */
    val wroteThumbnail: Boolean = false,
    /** Canonical page URL, for duplicate detection. */
    val pageUrl: String? = null,
)

/** Turns an ingest input into bytes the library can play. One implementation per [Origin]. */
interface MediaAcquirer {
    suspend fun acquire(job: AcquireJob, onProgress: suspend (Float?) -> Unit): Acquired
}

data class ProbeResult(
    val durationMs: Long?,
    val width: Int?,
    val height: Int?,
    val embeddedTitle: String?,
    val mimeType: String?,
    /** True if a thumbnail was written to the requested file. */
    val wroteThumbnail: Boolean,
)

/** Cheap metadata extraction: container headers plus a single frame; no transcoding. */
interface MediaProber {
    suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult
}
