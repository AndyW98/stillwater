package app.stillwater.ingest

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Videos (and audio): reads container headers and grabs one frame; never decodes or transcodes the whole file. */
class VideoProber(
    private val context: Context,
    private val storage: LibraryStorage,
    private val maxThumbEdge: Int = 640,
) : FileProber {

    override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        try {
            when (location) {
                is MediaLocation.Managed -> mmr.setDataSource(storage.resolve(location.relativePath).absolutePath)
                is MediaLocation.Reference -> mmr.setDataSource(context, Uri.parse(location.uri))
            }
            val duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val mime = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)

            val frameAtUs = ((duration ?: 0L) * 1000L / 10L).coerceIn(0L, 5_000_000L)
            val frame = runCatching { grabFrame(mmr, frameAtUs) }.getOrNull()
            val wrote = frame?.let { bmp ->
                runCatching {
                    thumbnailOut.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                }.isSuccess.also { bmp.recycle() }
            } ?: false

            ProbeResult(duration, width, height, title, mime, wrote, kind = FileKind.VIDEO)
        } finally {
            mmr.release()
        }
    }

    private fun grabFrame(mmr: MediaMetadataRetriever, atUs: Long): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            return mmr.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxThumbEdge, maxThumbEdge)
        }
        val full = mmr.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        val scale = maxThumbEdge.toFloat() / maxOf(full.width, full.height)
        if (scale >= 1f) return full
        return Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
            .also { if (it !== full) full.recycle() }
    }
}
