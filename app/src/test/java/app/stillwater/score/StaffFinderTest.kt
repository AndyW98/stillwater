package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StaffFinderTest {
    private fun page(width: Int, height: Int, lines: List<Int>, from: Int = 20, to: Int = width - 20): GrayImage {
        val px = IntArray(width * height) { 255 }
        for (y in lines) for (x in from until to) px[y * width + x] = 0
        return GrayImage(width, height, px)
    }

    @Test fun `finds two staves and crops between them`() {
        val first = listOf(50, 58, 66, 74, 82)
        val second = listOf(180, 188, 196, 204, 212)
        val img = page(400, 300, first + second)
        // A notehead-sized blob and a short ledger line must not count as staff lines.
        for (y in 120..126) for (x in 100..108) img.pixels[y * 400 + x] = 0
        val staves = StaffFinder.find(img)
        assertEquals(2, staves.size)
        assertEquals(50, staves[0].firstLine)
        assertEquals(82, staves[0].lastLine)
        assertEquals(8, staves[0].lineGap)
        assertEquals(10, staves[0].cropTop)
        assertEquals(122, staves[0].cropBottom)
        assertTrue("the crops must not overlap", staves[0].cropBottom < staves[1].cropTop)
        assertEquals(252, staves[1].cropBottom)
    }

    @Test fun `thick lines count once and a blank page has no staves`() {
        val thick = (0..4).flatMap { listOf(40 + it * 10, 41 + it * 10) }
        assertEquals(1, StaffFinder.find(page(300, 200, thick)).size)
        assertTrue(StaffFinder.find(GrayImage(50, 50, IntArray(2500) { 255 })).isEmpty())
    }
}
