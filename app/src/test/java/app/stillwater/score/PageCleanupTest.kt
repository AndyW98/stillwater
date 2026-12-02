package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCleanupTest {
    /** A light page on a dark table, with a shadow darkening the page towards the right and two staves on it. */
    private fun photo(): GrayImage {
        val w = 600
        val h = 500
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 60 until 540 && y in 40 until 460) 235 - (x - 60) * 110 / 480 else 70
        }
        for (top in listOf(120, 300)) for (line in 0 until 5) for (x in 100 until 500) {
            val paper = 235 - (x - 60) * 110 / 480
            px[(top + line * 10) * w + x] = paper - 120
        }
        return GrayImage(w, h, px)
    }

    @Test fun `the table turns white, the shadow becomes paper and the ink stays dark`() {
        val clean = PageCleanup.normalize(photo())
        assertEquals("table", 255, clean[10, 10])
        assertEquals("table beside the page", 255, clean[580, 250])
        assertTrue("paper in the shadow is light: ${clean[480, 200]}", clean[480, 200] > 200)
        assertTrue("ink in the shadow is dark: ${clean[480, 120]}", clean[480, 120] < 128)
        assertEquals(2, StaffFinder.find(clean).size)
    }

    @Test fun `otsu splits two levels between them and the max filter spreads the brightest`() {
        val t = PageCleanup.otsu(IntArray(100) { if (it < 50) 40 else 200 })
        assertTrue(t in 40 until 200)
        val m = PageCleanup.maxFilter(intArrayOf(0, 0, 9, 0, 0), 5, 1, 1)
        assertEquals(listOf(0, 9, 9, 9, 0), m.toList())
    }
}
