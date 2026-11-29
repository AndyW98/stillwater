package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.print.PageRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrintVersionTest {
    @Test fun `a hundred page score renders and frees each page before the next`() = runBlocking {
        var last: Bitmap? = null
        val drawn = mutableListOf<Int>()
        val wrote = writeVersionPages(100, arrayOf(PageRange.ALL_PAGES), { false }, renderPage = {
            assertTrue(last?.isRecycled != false)
            Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).also { last = it }
        }) { index, bitmap ->
            assertTrue(!bitmap.isRecycled)
            drawn += index
        }
        assertEquals((0 until 100).toList(), drawn)
        assertEquals(PageRange(0, 99), wrote.single())
        assertTrue(last!!.isRecycled)
    }

    @Test fun `only pages requested by the print system are rendered in order`() = runBlocking {
        val drew = mutableListOf<Int>()
        val wrote = writeVersionPages(4, arrayOf(PageRange(2, 10), PageRange(0, 0), PageRange(2, 2)), { false },
            renderPage = { Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888) },
        ) { index, _ -> drew += index }
        assertEquals(listOf(0, 2, 3), drew)
        assertEquals(listOf(PageRange(0, 0), PageRange(2, 3)), wrote.toList())
    }

    @Test fun `cancellation after rendering releases the bitmap and stops before writing it`() = runBlocking {
        val bitmaps = mutableListOf<Bitmap>()
        var cancelled = false
        val result = runCatching {
            writeVersionPages(100, arrayOf(PageRange.ALL_PAGES), { cancelled }, renderPage = {
                cancelled = true
                Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).also(bitmaps::add)
            }) { _, _ -> error("Cancelled pages should not be written") }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue(bitmaps.single().isRecycled)
    }
}
