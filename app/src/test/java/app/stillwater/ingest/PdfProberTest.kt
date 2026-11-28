package app.stillwater.ingest

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfProberTest {
    @get:Rule val tmp = TemporaryFolder()
    private val storage by lazy { LibraryStorage(tmp.newFolder("lib")) }

    /** A PDF of [pages] pages whose pages render at the size asked for; records what was asked. */
    private class FakePages(private val pages: Int, private val fail: Exception? = null) : PdfPages {
        val rendered = mutableListOf<Pair<Int, Int>>()
        var closed = false
        override fun open(fd: ParcelFileDescriptor): PdfDoc {
            fail?.let { fd.close(); throw it }
            return object : PdfDoc {
                override val pageCount = pages
                override fun renderPage(index: Int, maxEdge: Int): Bitmap {
                    rendered += index to maxEdge
                    return Bitmap.createBitmap(maxEdge * 3 / 4, maxEdge, Bitmap.Config.ARGB_8888)
                }
                override fun close() { closed = true; fd.close() }
            }
        }
    }

    private fun managedPdf(): MediaLocation.Managed {
        storage.tempFile("p").writeBytes("%PDF-1.4 fake".toByteArray())
        return MediaLocation.Managed(storage.commitTemp("p", null, "pdf"))
    }

    private fun prober(pages: PdfPages) = PdfProber(ApplicationProvider.getApplicationContext(), storage, pages)

    @Test fun `counts pages and writes a first-page thumbnail`() = runTest {
        val pages = FakePages(3)
        val thumb = storage.thumbnailFile("p")
        val r = prober(pages).probe(managedPdf(), thumb)
        assertEquals(FileKind.PDF, r.kind)
        assertEquals(3, r.pageCount)
        assertEquals("application/pdf", r.mimeType)
        assertTrue(r.wroteThumbnail)
        assertTrue(thumb.length() > 0)
        assertEquals(listOf(0 to 640), pages.rendered)
        assertTrue(pages.closed)
    }

    @Test fun `a PDF the renderer refuses is reported as unreadable`() = runTest {
        val thumb = storage.thumbnailFile("p")
        val e = runCatching { prober(FakePages(3, SecurityException("password"))).probe(managedPdf(), thumb) }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals("Can't open this PDF", e!!.message)
        assertFalse(thumb.exists())
    }
}
