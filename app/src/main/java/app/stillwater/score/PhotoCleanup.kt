package app.stillwater.score

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Makes a phone photo of sheet music look like a scan before staff detection (#71, stage 3):
 * evens out the lighting, then straightens it so staff lines run level.
 */
object PhotoCleanup {
    /** Largest tilt looked for, in degrees: a photo held roughly level. */
    const val MAX_SKEW = 6.0

    fun prepare(photo: GrayImage): GrayImage {
        val flat = flatten(photo)
        val skew = skewDegrees(flat)
        return if (kotlin.math.abs(skew) < 0.1) flat else rotate(flat, skew)
    }

    /**
     * Divides each pixel by the local paper brightness (the brightest nearby level, estimated with a box mean of a
     * window ~1/12 of the image), so shadows and uneven light become white paper and ink stays dark.
     */
    fun flatten(img: GrayImage): GrayImage {
        val w = img.width
        val h = img.height
        val r = (maxOf(w, h) / 24).coerceAtLeast(4)
        // Integral image of the pixels for O(1) box means.
        val sum = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += img[x, y]
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        fun mean(x0: Int, y0: Int, x1: Int, y1: Int): Int {
            val a = sum[y0 * (w + 1) + x0]
            val b = sum[y0 * (w + 1) + x1]
            val c = sum[y1 * (w + 1) + x0]
            val d = sum[y1 * (w + 1) + x1]
            return ((d - b - c + a) / ((x1 - x0) * (y1 - y0))).toInt()
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = (y - r).coerceAtLeast(0)
            val y1 = (y + r + 1).coerceAtMost(h)
            for (x in 0 until w) {
                val x0 = (x - r).coerceAtLeast(0)
                val x1 = (x + r + 1).coerceAtMost(w)
                // Ink pulls the mean down a little; the paper level sits a bit above it.
                val paper = (mean(x0, y0, x1, y1) * 1.08).coerceIn(32.0, 255.0)
                out[y * w + x] = (img[x, y] * 255.0 / paper).roundToInt().coerceIn(0, 255)
            }
        }
        return GrayImage(w, h, out)
    }

    /**
     * The tilt a of the staff lines in degrees: lines run along y = y0 + x·tan(a) (image y points down), so
     * [rotate] by a levels them. Found as the angle whose dark-pixel row profile is sharpest: a coarse search on a
     * reduced image, then a finer one.
     */
    fun skewDegrees(img: GrayImage): Double {
        val step = maxOf(1, maxOf(img.width, img.height) / 600)
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        var y = 0
        while (y < img.height) {
            var x = 0
            while (x < img.width) {
                if (img[x, y] < 128) { xs += x / step; ys += y / step }
                x += step
            }
            y += step
        }
        if (xs.size < 50) return 0.0
        val rows = img.height / step + img.width / step + 2
        fun sharpness(deg: Double): Double {
            val t = deg * PI / 180
            val s = sin(t)
            val c = cos(t)
            val bins = IntArray(rows * 2)
            for (i in xs.indices) {
                val ry = (ys[i] * c - xs[i] * s).roundToInt() + rows
                if (ry in bins.indices) bins[ry]++
            }
            return bins.sumOf { it.toDouble() * it }
        }
        fun best(from: Double, to: Double, by: Double): Double {
            var bestDeg = 0.0
            var bestScore = -1.0
            var d = from
            while (d <= to + 1e-9) {
                val score = sharpness(d)
                if (score > bestScore) { bestScore = score; bestDeg = d }
                d += by
            }
            return bestDeg
        }
        val coarse = best(-MAX_SKEW, MAX_SKEW, 0.5)
        return best(coarse - 0.5, coarse + 0.5, 0.1)
    }

    /** Rotates by [degrees] (counter-clockwise for positive) about the centre; uncovered corners become white. */
    fun rotate(img: GrayImage, degrees: Double): GrayImage {
        val t = degrees * PI / 180
        val s = sin(t)
        val c = cos(t)
        val cx = img.width / 2.0
        val cy = img.height / 2.0
        val out = IntArray(img.width * img.height)
        for (y in 0 until img.height) {
            for (x in 0 until img.width) {
                // Inverse mapping: where in the source does this output pixel come from?
                val dx = x - cx
                val dy = y - cy
                val sx = (dx * c - dy * s + cx).roundToInt()
                val sy = (dx * s + dy * c + cy).roundToInt()
                out[y * img.width + x] = if (sx in 0 until img.width && sy in 0 until img.height) img[sx, sy] else 255
            }
        }
        return GrayImage(img.width, img.height, out)
    }
}
