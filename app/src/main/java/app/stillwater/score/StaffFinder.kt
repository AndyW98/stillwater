package app.stillwater.score

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A grayscale page: [pixels] holds 0 (black) to 255 (white), row by row. */
class GrayImage(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(pixels.size == width * height) { "pixels must be width × height" } }
    operator fun get(x: Int, y: Int) = pixels[y * width + x]
}

/** One staff found on a page: its five-line block and the band to crop around it (rows, inclusive). */
data class Staff(val firstLine: Int, val lastLine: Int, val lineGap: Int, val cropTop: Int, val cropBottom: Int)

/**
 * Finds the staves on a printed page by their lines: rows where most of the width is dark. Each staff
 * is cropped with room for ledger lines and markings, never past the middle of the gap to its
 * neighbours. Works on level pages (PDFs, scans); a photo needs straightening first (#71 stage 3).
 */
object StaffFinder {
    /** A row counts as a staff line when this share of its pixels is dark (relative to the darkest row). */
    private const val LINE_SHARE = 0.5
    private const val DARK = 128

    fun find(image: GrayImage): List<Staff> {
        val dark = IntArray(image.height) { y -> (0 until image.width).count { x -> image[x, y] < DARK } }
        val peak = dark.maxOrNull() ?: return emptyList()
        if (peak < image.width / 4) return emptyList()
        val threshold = max(1, (peak * LINE_SHARE).roundToInt())

        // Consecutive line rows form one (thick) line; keep its centre.
        val lines = mutableListOf<Int>()
        var y = 0
        while (y < image.height) {
            if (dark[y] >= threshold) {
                val start = y
                while (y < image.height && dark[y] >= threshold) y++
                lines += (start + y - 1) / 2
            } else y++
        }
        if (lines.size < 4) return emptyList()

        // Lines a staff-gap apart belong together; a much bigger gap starts the next staff.
        val gaps = lines.zipWithNext { a, b -> b - a }.sorted()
        val gap = gaps[gaps.size / 4].coerceAtLeast(2) // a low quantile: most gaps are inside staves
        val groups = mutableListOf(mutableListOf(lines.first()))
        for ((a, b) in lines.zipWithNext()) {
            if (b - a <= gap * 2) groups.last() += b else groups += mutableListOf(b)
        }
        val staves = groups.filter { it.size >= 4 }.map { it.first() to it.last() }

        return staves.mapIndexed { i, (top, bottom) ->
            val above = staves.getOrNull(i - 1)?.second?.let { (it + top) / 2 } ?: 0
            val below = staves.getOrNull(i + 1)?.first?.let { (bottom + it) / 2 } ?: (image.height - 1)
            Staff(
                firstLine = top, lastLine = bottom, lineGap = gap,
                cropTop = max(above, top - gap * 5), cropBottom = min(below, bottom + gap * 5),
            )
        }
    }
}
