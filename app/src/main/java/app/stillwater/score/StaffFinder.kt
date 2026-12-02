package app.stillwater.score

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A grayscale page: [pixels] holds 0 (black) to 255 (white), row by row. */
class GrayImage(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(pixels.size == width * height) { "pixels must be width × height" } }
    operator fun get(x: Int, y: Int) = pixels[y * width + x]
}

/**
 * One staff found on a page: it runs from column [x0] to [x1], its centre line follows y = c0 + c1·x + c2·x²
 * (level, tilted or curved), and its lines are [gap] pixels apart.
 */
data class Staff(val x0: Int, val x1: Int, val c0: Double, val c1: Double, val c2: Double, val gap: Double) {
    fun centreAt(x: Double) = c0 + c1 * x + c2 * x * x
    /** The centre's height in the middle of the staff, for ordering and spacing. */
    val y: Double get() = centreAt((x0 + x1) / 2.0)
}

/**
 * Finds the staves on a page cleaned by [PageCleanup]. The page is cut into vertical strips and five evenly spaced
 * lines are looked for in each, so lines that slope or bend across a photo, short last lines of a piece and thin
 * anti-aliased lines are all found; the strips are then joined into staves. In the #50 bench this found every staff
 * on 8 of 8 clean pages and 8 of 8 framed photos, where the earlier whole-row finder found 3 and 0.
 */
object StaffFinder {
    private const val STRIPS = 16

    fun find(page: GrayImage): List<Staff> {
        val w = page.width
        val h = page.height
        if (w < STRIPS * 4 || h < 20) return emptyList()
        val lines = horizontalRuns(ink(page), w, h, max(10, w / 60))
        val sw = w / STRIPS

        // Per strip: the centre and spacing of each group of five evenly spaced lines.
        class Found(val strip: Int, val centre: Double, val gap: Double)
        val found = ArrayList<Found>()
        for (i in 0 until STRIPS) {
            val prof = DoubleArray(h)
            for (y in 0 until h) {
                var n = 0
                for (x in i * sw until (i + 1) * sw) if (lines[y * w + x]) n++
                prof[y] = n.toDouble()
            }
            val smooth = DoubleArray(h) { y ->
                prof[y] + 0.5 * (if (y > 0) prof[y - 1] else 0.0) + 0.5 * (if (y < h - 1) prof[y + 1] else 0.0)
            }
            val threshold = sw * 0.4
            val ys = ArrayList<Double>()
            var y = 0
            while (y < h) {
                if (smooth[y] >= threshold) {
                    val start = y
                    while (y < h && smooth[y] >= threshold) y++
                    ys += (start + y - 1) / 2.0
                } else y++
            }
            var j = 0
            while (j + 4 < ys.size) {
                val gaps = (0 until 4).map { ys[j + it + 1] - ys[j + it] }
                if (gaps.min() > 2 && gaps.max() / gaps.min() < 1.35) {
                    found += Found(i, (ys[j] + ys[j + 4]) / 2, gaps.average())
                    j += 5
                } else j++
            }
        }
        if (found.isEmpty()) return emptyList()
        val gap = found.map { it.gap }.sorted()[found.size / 2]

        // Join strips into tracks: each group continues the nearest track that ended within a few strips.
        val tracks = ArrayList<MutableList<Found>>()
        for (f in found.sortedBy { it.strip }) {
            val best = tracks.filter { t ->
                val last = t.last()
                last.strip < f.strip && f.strip - last.strip <= 4 && abs(last.centre - f.centre) < gap * 2.5 * (f.strip - last.strip)
            }.minByOrNull { abs(it.last().centre - f.centre) }
            if (best != null) best += f else tracks += mutableListOf(f)
        }
        // A staff interrupted for a few strips (a long beam, a gap in the line) leaves two tracks: join them.
        val merged = ArrayList<MutableList<Found>>()
        for (t in tracks.sortedBy { it.first().strip }) {
            val into = merged.firstOrNull { m -> m.last().strip < t.first().strip && abs(m.last().centre - t.first().centre) < gap * 2 }
            if (into != null) into += t else merged += t.toMutableList()
        }
        return merged.filter { it.size >= max(3, STRIPS / 5) }.map { t ->
            val xs = t.map { (it.strip + 0.5) * sw }
            val cs = t.map { it.centre }
            val c = fit(xs, cs, if (t.size >= 5) 2 else 1)
            val x0 = max(0, (xs.min() - sw * 1.6).toInt())
            val x1 = min(w, (xs.max() + sw * 1.6).toInt())
            Staff(x0, x1, c[0], c[1], c[2], gap)
        }.sortedBy { it.y }
    }

    /**
     * The staff [index] of [staves], resampled along its centre curve so its lines run level: up to six line gaps
     * above and below, never past halfway to a neighbouring staff.
     */
    fun straighten(page: GrayImage, staves: List<Staff>, index: Int): GrayImage {
        val s = staves[index]
        val (up, down) = window(staves, index)
        val outW = s.x1 - s.x0
        val outH = max(1, (up + down).toInt())
        val out = IntArray(outW * outH)
        for (ox in 0 until outW) {
            val x = (s.x0 + ox).toDouble()
            val cy = s.centreAt(x)
            for (oy in 0 until outH) out[oy * outW + ox] = sample(page, x, cy - up + oy)
        }
        return GrayImage(outW, outH, out)
    }

    /**
     * How far [straighten] reaches above and below staff [index]'s centre: the centre is row `up` of the straightened
     * line, and straightened (x, y) is page (x0 + x, centreAt(x0 + x) - up + y).
     */
    fun window(staves: List<Staff>, index: Int): Pair<Double, Double> {
        val s = staves[index]
        var up = 6.0 * s.gap
        var down = 6.0 * s.gap
        staves.getOrNull(index - 1)?.let { up = min(up, (s.y - it.y) / 2) }
        staves.getOrNull(index + 1)?.let { down = min(down, (it.y - s.y) / 2) }
        return up to down
    }

    /** [line] cut into a left and a right half that overlap by a sixteenth of its width, as read in the #50 bench. */
    fun halves(line: GrayImage): List<GrayImage> {
        val mid = line.width / 2
        val overlap = line.width / 16
        return listOf(crop(line, 0, min(line.width, mid + overlap)), crop(line, max(0, mid - overlap), line.width))
    }

    /** True when [page] has enough ink to hold music (more than a speck or two). */
    fun hasInk(page: GrayImage): Boolean = page.pixels.count { it < 128 } > page.pixels.size / 500

    private fun crop(img: GrayImage, from: Int, to: Int): GrayImage {
        val w = to - from
        return GrayImage(w, img.height, IntArray(w * img.height) { i -> img[from + i % w, i / w] })
    }

    /** White outside the page; bilinear between pixels. */
    private fun sample(img: GrayImage, x: Double, y: Double): Int {
        if (x < 0 || y < 0 || x > img.width - 1 || y > img.height - 1) return 255
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val x1 = min(x0 + 1, img.width - 1)
        val y1 = min(y0 + 1, img.height - 1)
        val fx = x - x0
        val fy = y - y0
        val top = img[x0, y0] * (1 - fx) + img[x1, y0] * fx
        val bottom = img[x0, y1] * (1 - fx) + img[x1, y1] * fx
        return (top * (1 - fy) + bottom * fy).roundToInt()
    }

    /** Ink: pixels at least 12 levels darker than the mean of the 25×25 square around them. */
    internal fun ink(page: GrayImage): BooleanArray {
        val w = page.width
        val h = page.height
        val sum = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += page[x, y]
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        val r = 12
        return BooleanArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val xa = max(0, x - r)
            val xb = min(w, x + r + 1)
            val ya = max(0, y - r)
            val yb = min(h, y + r + 1)
            val total = sum[yb * (w + 1) + xb] - sum[ya * (w + 1) + xb] - sum[yb * (w + 1) + xa] + sum[ya * (w + 1) + xa]
            val mean = total.toDouble() / ((xb - xa) * (yb - ya))
            page.pixels[i] <= mean - 12
        }
    }

    /** Keeps only horizontal runs of ink at least [minRun] long: staff lines, not noteheads, stems or text. */
    internal fun horizontalRuns(ink: BooleanArray, w: Int, h: Int, minRun: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                if (!ink[y * w + x]) { x++; continue }
                val start = x
                while (x < w && ink[y * w + x]) x++
                if (x - start >= minRun) for (k in start until x) out[y * w + k] = true
            }
        }
        return out
    }

    /** Least-squares polynomial of [degree] (1 or 2) through the points; coefficients c0, c1, c2 (c2 = 0 for lines). */
    internal fun fit(xs: List<Double>, ys: List<Double>, degree: Int): DoubleArray {
        val n = degree + 1
        // Normal equations, scaled so x stays near 1 for a well-conditioned solve.
        val scale = max(1.0, xs.maxOf { abs(it) })
        val a = Array(n) { DoubleArray(n + 1) }
        for (k in xs.indices) {
            val x = xs[k] / scale
            val p = DoubleArray(2 * n - 1) { e -> Math.pow(x, e.toDouble()) }
            for (r in 0 until n) {
                for (c in 0 until n) a[r][c] += p[r + c]
                a[r][n] += p[r] * ys[k]
            }
        }
        for (col in 0 until n) {
            val pivot = (col until n).maxBy { abs(a[it][col]) }
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            if (abs(a[col][col]) < 1e-12) return doubleArrayOf(ys.average(), 0.0, 0.0)
            for (r in 0 until n) if (r != col) {
                val f = a[r][col] / a[col][col]
                for (c in col..n) a[r][c] -= f * a[col][c]
            }
        }
        val scaled = DoubleArray(n) { a[it][n] / a[it][it] }
        return DoubleArray(3) { e -> if (e < n) scaled[e] / Math.pow(scale, e.toDouble()) else 0.0 }
    }
}
