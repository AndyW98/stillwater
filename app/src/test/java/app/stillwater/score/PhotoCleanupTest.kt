package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

class PhotoCleanupTest {
    /** Two five-line staves tilted by [degrees], on paper that darkens towards the right (a shadow). */
    private fun photo(degrees: Double, shadow: Boolean = false): GrayImage {
        val w = 600
        val h = 400
        val px = IntArray(w * h) { i -> if (shadow) 230 - (i % w) * 120 / w else 255 }
        val slope = tan(degrees * PI / 180)
        val starts = listOf(80, 92, 104, 116, 128, 250, 262, 274, 286, 298)
        for (y0 in starts) for (x in 40 until 560) {
            val y = (y0 + (x - 300) * slope).roundToInt()
            if (y in 0 until h) px[y * w + x] = if (shadow) 40 - (x * 30 / w) else 0
        }
        return GrayImage(w, h, px)
    }

    @Test fun `the tilt is measured and straightening makes the staves findable`() {
        val tilted = photo(3.0)
        assertTrue("a 3° tilt hides the staves from the finder", StaffFinder.find(tilted).size < 2)
        assertEquals(3.0, PhotoCleanup.skewDegrees(tilted), 0.25)
        assertEquals(-2.0, PhotoCleanup.skewDegrees(photo(-2.0)), 0.25)
        val fixed = PhotoCleanup.prepare(tilted)
        assertEquals(2, StaffFinder.find(fixed).size)
    }

    @Test fun `flattening turns a shadow into white paper and keeps the ink`() {
        val flat = PhotoCleanup.flatten(photo(0.0, shadow = true))
        assertTrue("paper in the shadow becomes light", flat[500, 200] > 200)
        assertTrue("ink stays dark", flat[500, 80] < 100)
        assertEquals(2, StaffFinder.find(flat).size)
        assertTrue(abs(PhotoCleanup.skewDegrees(flat)) < 0.25)
    }
}
