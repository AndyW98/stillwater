package app.stillwater.score

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Makes a page or photo of sheet music look like a clean scan before staves are found: the table or background
 * around a photographed page becomes white, and uneven light and shadows become white paper with dark ink.
 * Tested against simulated phone photos in the #50 bench: the earlier mean-based flattening turned the table edge
 * into dark bands that hid every staff.
 */
object PageCleanup {
    fun normalize(image: GrayImage): GrayImage {
        val w = image.width
        val h = image.height
        val mask = pageMask(image)
        val g = image.pixels
        // The paper's brightness near each pixel: the local maximum (ink is darker than paper), then smoothed. Taken
        // from the whole image, so the paper beside the table edge is measured against paper, not a filled-in white.
        val k = max(15, max(w, h) / 40) or 1
        val paper = blur(maxFilter(g, w, h, k / 2), w, h, k / 2)
        val out = IntArray(w * h) { i ->
            if (!mask[i]) 255 else (g[i] * 255.0 / max(paper[i], 1)).roundToInt().coerceIn(0, 255)
        }
        return GrayImage(w, h, out)
    }

    /**
     * The paper: the largest bright region (found on a 4× smaller, blurred copy and thresholded by Otsu's method),
     * filled across its rows and columns and pulled in a little from its edge, whose shading would read as ink.
     */
    internal fun pageMask(image: GrayImage): BooleanArray {
        val s = 4
        val sw = max(1, image.width / s)
        val sh = max(1, image.height / s)
        val small = IntArray(sw * sh) { i ->
            val x0 = (i % sw) * s
            val y0 = (i / sw) * s
            var sum = 0
            var n = 0
            for (y in y0 until min(y0 + s, image.height)) for (x in x0 until min(x0 + s, image.width)) { sum += image[x, y]; n++ }
            sum / max(n, 1)
        }
        val blurred = blur(small, sw, sh, 4)
        // Halfway between the dark class and Otsu's split: only clearly table-dark areas are left out, so paper in a
        // deep shadow (which Otsu's split alone can cut off) stays on the page.
        val split = otsu(blurred)
        val dark = blurred.filter { it <= split }
        val threshold = if (dark.isEmpty()) split.toDouble() else (dark.average() + split) / 2
        val bright = BooleanArray(sw * sh) { blurred[it].toDouble() > threshold }
        val page = largestRegion(bright, sw, sh)
        if (page.none { it }) return BooleanArray(image.width * image.height) { true }
        // Fill holes (the music) along rows and columns, then keep what both agree on: a convex-ish page shape.
        val rows = BooleanArray(sw * sh)
        val cols = BooleanArray(sw * sh)
        val inset = 2
        for (y in 0 until sh) {
            var a = -1
            var b = -1
            for (x in 0 until sw) if (page[y * sw + x]) { if (a < 0) a = x; b = x }
            if (a >= 0) for (x in a + inset..b - inset) rows[y * sw + x] = true
        }
        for (x in 0 until sw) {
            var a = -1
            var b = -1
            for (y in 0 until sh) if (page[y * sw + x]) { if (a < 0) a = y; b = y }
            if (a >= 0) for (y in a + inset..b - inset) cols[y * sw + x] = true
        }
        return BooleanArray(image.width * image.height) { i ->
            val x = min((i % image.width) / s, sw - 1)
            val y = min((i / image.width) / s, sh - 1)
            rows[y * sw + x] && cols[y * sw + x]
        }
    }

    private fun largestRegion(on: BooleanArray, w: Int, h: Int): BooleanArray {
        val label = IntArray(w * h)
        val queue = IntArray(w * h)
        var best = 0
        var bestSize = 0
        var next = 0
        for (start in on.indices) {
            if (!on[start] || label[start] != 0) continue
            next++
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = next
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                fun visit(q: Int) { if (on[q] && label[q] == 0) { label[q] = next; queue[tail++] = q } }
                if (x > 0) visit(p - 1)
                if (x < w - 1) visit(p + 1)
                if (y > 0) visit(p - w)
                if (y < h - 1) visit(p + w)
            }
            if (tail > bestSize) { bestSize = tail; best = next }
        }
        return BooleanArray(w * h) { best != 0 && label[it] == best }
    }

    /** Otsu's threshold: the grey level that best splits the histogram into two classes. */
    internal fun otsu(pixels: IntArray): Int {
        val hist = IntArray(256)
        for (v in pixels) hist[v.coerceIn(0, 255)]++
        val total = pixels.size.toDouble()
        var sumAll = 0.0
        for (i in 0..255) sumAll += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = 0.0
        var threshold = 127
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; threshold = t }
        }
        return threshold
    }

    /** Approximately Gaussian blur: three box blurs of [radius], rows then columns. */
    internal fun blur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        var a = src
        repeat(3) { a = boxColumns(boxRows(a, w, h, radius), w, h, radius) }
        return a
    }

    private fun boxRows(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0L
            // Edge pixels repeat beyond the border.
            for (x in -r..r) sum += src[row + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                out[row + x] = (sum / (2 * r + 1)).toInt()
                sum += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
            }
        }
        return out
    }

    private fun boxColumns(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val out = IntArray(w * h)
        for (x in 0 until w) {
            var sum = 0L
            for (y in -r..r) sum += src[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = (sum / (2 * r + 1)).toInt()
                sum += src[(y + r + 1).coerceAtMost(h - 1) * w + x] - src[(y - r).coerceAtLeast(0) * w + x]
            }
        }
        return out
    }

    /** The maximum over a (2r+1)² square around each pixel, in linear time (a monotonic queue per row and column). */
    internal fun maxFilter(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        fun pass(input: IntArray, length: Int, lines: Int, at: (line: Int, i: Int) -> Int): IntArray {
            val out = IntArray(input.size)
            val idx = IntArray(length)
            for (line in 0 until lines) {
                var head = 0
                var tail = 0
                var added = 0
                fun value(i: Int) = input[at(line, i)]
                for (i in 0 until length) {
                    // Window [i-r, i+r]: add up to i+r, drop below i-r.
                    while (added <= min(i + r, length - 1)) {
                        while (tail > head && value(idx[tail - 1]) <= value(added)) tail--
                        idx[tail++] = added
                        added++
                    }
                    while (idx[head] < i - r) head++
                    out[at(line, i)] = value(idx[head])
                }
            }
            return out
        }
        val rows = pass(src, w, h) { y, x -> y * w + x }
        return pass(rows, h, w) { x, y -> y * w + x }
    }
}
