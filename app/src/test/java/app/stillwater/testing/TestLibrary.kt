package app.stillwater.testing

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.data.local.IngestScheduler
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.RoomIngestIndex
import app.stillwater.ingest.Acquired
import app.stillwater.ingest.AcquireJob
import app.stillwater.ingest.IngestPipeline
import app.stillwater.ingest.IngestRequest
import app.stillwater.ingest.MediaAcquirer
import app.stillwater.ingest.MediaProber
import app.stillwater.ingest.ProbeResult
import app.stillwater.storage.LibraryStorage
import java.io.File

/**
 * In-memory Room + real LocalLibrary/pipeline, with an acquirer that writes [payload] instead of
 * downloading. For Robolectric tests.
 */
class TestLibrary(root: File, private val payload: ByteArray = ByteArray(1024) { it.toByte() }) {
    val db: StillwaterDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java,
    ).allowMainThreadQueries().build()
    val storage = LibraryStorage(root)

    private val acquirer = object : MediaAcquirer {
        override suspend fun acquire(job: AcquireJob, onProgress: suspend (Float?) -> Unit): Acquired {
            if (job.storageMode == StorageMode.REFERENCE) {
                return Acquired(MediaLocation.Reference(job.input), payload.size.toLong(), "video/mp4", null)
            }
            storage.tempFile(job.videoId).writeBytes(payload)
            return Acquired(MediaLocation.Managed(storage.commitTemp(job.videoId, job.folderId, "mp4")), payload.size.toLong(), "video/mp4", null)
        }
    }
    val prober = object : MediaProber {
        override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult {
            thumbnailOut.writeBytes(byteArrayOf(1, 2, 3))
            return ProbeResult(60_000, 1280, 720, null, "video/mp4", wroteThumbnail = true)
        }
    }
    val pipeline = IngestPipeline(
        RoomIngestIndex(db.localVideos()), storage,
        mapOf(Origin.REMOTE_LINK to acquirer, Origin.LOCAL_FILE to acquirer), prober,
    )
    val library = LocalLibrary(db, storage, pipeline, object : IngestScheduler {
        override fun enqueue(videoId: String, needsNetwork: Boolean) {}
        override fun cancel(videoId: String) {}
    }, prober)

    /** Submit + process synchronously. */
    suspend fun add(request: IngestRequest): String = library.ingest(request).also { pipeline.process(it) }

    fun close() = db.close()
}
