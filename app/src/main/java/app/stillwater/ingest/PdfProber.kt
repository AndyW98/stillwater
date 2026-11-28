package app.stillwater.ingest

import android.content.Context
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/**
 * PDFs: counts pages and renders page 1 as the thumbnail. Unlike the video prober this is not
 * best-effort: a PDF the renderer can't open (corrupt, encrypted) can't be read, so the ingest fails.
 */
class PdfProber(
    private val context: Context,
    private val storage: LibraryStorage,
    private val pages: PdfPages,
    private val maxThumbEdge: Int = 640,
) : FileProber {

    override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult = withContext(Dispatchers.IO) {
        val fd = open(location)
        val doc = try {
            pages.open(fd)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw UnreadableFileException("Can't open this PDF", e)
        }
        doc.use {
            val wrote = it.pageCount > 0 && runCatching {
                val bmp = it.renderPage(0, maxThumbEdge)
                try {
                    thumbnailOut.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 82, out) }
                } finally {
                    bmp.recycle()
                }
            }.onFailure { thumbnailOut.delete() }.isSuccess
            ProbeResult(
                durationMs = null, width = null, height = null, embeddedTitle = null,
                mimeType = "application/pdf", wroteThumbnail = wrote, kind = FileKind.PDF, pageCount = it.pageCount,
            )
        }
    }

    private fun open(location: MediaLocation): ParcelFileDescriptor = when (location) {
        is MediaLocation.Managed ->
            ParcelFileDescriptor.open(storage.resolve(location.relativePath), ParcelFileDescriptor.MODE_READ_ONLY)
        is MediaLocation.Reference ->
            context.contentResolver.openFileDescriptor(location.uri.toUri(), "r")
                ?: throw FileNotFoundException("Can't read ${location.uri}")
    }
}
