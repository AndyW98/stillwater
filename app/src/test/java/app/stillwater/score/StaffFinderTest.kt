package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

class StaffFinderTest {
    /**
     * A page with five-line staves whose centres start at [tops], [gap] apart. Lines run from [from] to [to] (per
     * staff), slope by [degrees], bend by [curl] pixels across the width, and are drawn with [ink] darkness.
     */
    private fun page(
        w: Int = 800, h: Int = 600, tops: List<Int>, gap: Int = 10, degrees: Double = 0.0, curl: Double = 0.0,
        ink: Int = 0, spans: List<IntRange> = tops.map { 40 until w - 40 }, thin: Boolean = false,
    ): GrayImage {
        val px = IntArray(w * h) { 255 }
        val slope = tan(degrees * PI / 180)
        tops.forEachIndexed { s, top ->
            for (line in 0 until 5) for (x in spans[s]) {
                val yf = top + line * gap + (x - w / 2) * slope + curl * sin(PI * x / w)
                if (thin) {
                    // A one-pixel line falling between two rows: two light-grey rows, as anti-aliasing draws it.
                    val y = yf.toInt()
                    if (y in 0 until h - 1) { px[y * w + x] = 150; px[(y + 1) * w + x] = 150 }
                } else {
                    val y = yf.roundToInt()
                    if (y in 0 until h) px[y * w + x] = ink
                }
            }
            // Some notes: blobs on the lines, which must not count as lines.
            for (n in 0 until 12) {
                val cx = 80 + n * 55
                if (cx !in spans[s]) continue
                val cy = (top + (n % 5) * gap + (cx - w / 2) * slope + curl * sin(PI * cx / w)).roundToInt()
                for (y in cy - 3..cy + 3) for (x in cx - 5..cx + 5) if (y in 0 until h) px[y * w + x] = ink
            }
        }
        return GrayImage(w, h, px)
    }

    private fun found(img: GrayImage) = StaffFinder.find(PageCleanup.normalize(img))

    @Test fun `finds level staves in order, with their spacing`() {
        val staves = found(page(tops = listOf(80, 230, 380)))
        assertEquals(3, staves.size)
        assertEquals(listOf(100.0, 250.0, 400.0), staves.map { (it.y / 5).roundToInt() * 5.0 })
        assertEquals(10.0, staves[0].gap, 0.6)
    }

    @Test fun `a short last line of a piece still counts`() {
        // The old finder needed every line to be half as dark as the darkest row, so it dropped this one.
        val staves = found(page(tops = listOf(80, 230, 380), spans = listOf(40 until 760, 40 until 760, 40 until 360)))
        assertEquals(3, staves.size)
        assertTrue("the short line ends where its music does", staves[2].x1 < 520)
    }

    @Test fun `thin anti-aliased lines are found`() {
        assertEquals(2, found(page(tops = listOf(100, 300), thin = true)).size)
    }

    @Test fun `tilted and curled staves are found and straightened level`() {
        val img = page(tops = listOf(150, 350), degrees = 3.0, curl = 18.0)
        val clean = PageCleanup.normalize(img)
        val staves = StaffFinder.find(clean)
        assertEquals(2, staves.size)
        val line = StaffFinder.straighten(clean, staves, 0)
        // Straightened, each staff line is a row that is dark nearly all the way across.
        val darkRows = (0 until line.height).count { y -> (0 until line.width).count { x -> line[x, y] < 128 } > line.width * 0.6 }
        assertTrue("found $darkRows dark rows", darkRows in 5..10)
    }

    @Test fun `halves overlap and together cover the line`() {
        val line = GrayImage(160, 10, IntArray(1600) { it % 160 })
        val (left, right) = StaffFinder.halves(line)
        assertEquals(90, left.width)
        assertEquals(90, right.width)
        assertEquals(0, left[0, 0])
        assertEquals(159, right[right.width - 1, 0])
        assertEquals(70, right[0, 0])
    }

    @Test fun `a blank page has no staves and no ink`() {
        val blank = GrayImage(400, 300, IntArray(120_000) { 255 })
        assertTrue(found(blank).isEmpty())
        assertTrue(!StaffFinder.hasInk(PageCleanup.normalize(blank)))
    }

    @Test fun `a straight or curved fit recovers the points`() {
        val xs = listOf(0.0, 100.0, 200.0, 300.0, 400.0)
        val c = StaffFinder.fit(xs, xs.map { 5 + 0.1 * it + 0.001 * it * it }, 2)
        assertEquals(5.0, c[0], 1e-6); assertEquals(0.1, c[1], 1e-6); assertEquals(0.001, c[2], 1e-9)
    }
}
