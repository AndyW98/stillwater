package app.stillwater.ui.reader

import kotlin.math.ceil

/**
 * Turns a PDF page's embedded text (one run per line, in the file's own order) into something worth speaking:
 * line-break hyphens are joined, lines run together into paragraphs, whitespace is collapsed, and page numbers and
 * running headers or footers are dropped.
 *
 * Reading order, columns and footnotes are whatever the PDF's text layer says; this only tidies it.
 */
internal object PdfSpeechText {
    /** Lines that look like a running header/footer on at least this share of the sampled pages are dropped. */
    private const val REPEAT_SHARE = 0.4
    private const val MIN_SAMPLE_PAGES = 3

    /** How many lines at the top and bottom of a page can be a running header or footer. */
    private const val EDGE_LINES = 2

    private val pageNumber = Regex("""^\W*(?:page\s+)?\d{1,4}(?:\s*(?:of|/)\s*\d{1,4})?\W*$""", RegexOption.IGNORE_CASE)
    private val digits = Regex("""\d+""")
    private val spaces = Regex("""\s+""")

    /** Header/footer lines (digits masked, lower case) that repeat across [samples], the raw text of several pages. */
    fun repeatedLines(samples: List<String>): Set<String> {
        if (samples.size < MIN_SAMPLE_PAGES) return emptySet()
        val counts = HashMap<String, Int>()
        for (page in samples) {
            edgeLines(page).map(::key).filter { it.isNotEmpty() }.toSet().forEach { counts.merge(it, 1, Int::plus) }
        }
        val needed = maxOf(2, ceil(samples.size * REPEAT_SHARE).toInt())
        return counts.filterValues { it >= needed }.keys
    }

    /** Speakable text for one page: paragraphs separated by a blank line. Empty when nothing speakable is left. */
    fun clean(raw: String, repeated: Set<String> = emptySet()): String {
        val lines = raw.lines().map { it.replace('\u00A0', ' ').trim() }
        val nonBlank = lines.indices.filter { lines[it].isNotEmpty() }
        // Only a page with a body between its edges has headers and footers to drop.
        val edge = if (nonBlank.size > 2 * EDGE_LINES) (nonBlank.take(EDGE_LINES) + nonBlank.takeLast(EDGE_LINES)).toSet() else emptySet()
        val kept = lines.mapIndexedNotNull { i, line ->
            when {
                line.isEmpty() -> ""
                pageNumber.matches(line) -> null
                i in edge && key(line) in repeated -> null
                else -> line
            }
        }
        val paragraphs = mutableListOf<StringBuilder>()
        var current: StringBuilder? = null
        for (line in kept) {
            if (line.isEmpty()) { current = null; continue }
            val open = current
            if (open == null) {
                current = StringBuilder(line).also { paragraphs += it }
            } else if (endsWithBreakHyphen(open) && line.first().isLowerCase()) {
                open.setLength(open.length - 1)
                open.append(line)
            } else {
                open.append(' ').append(line)
            }
        }
        return paragraphs.map { spaces.replace(it, " ").trim() }.filter { p -> p.any(Char::isLetterOrDigit) }.joinToString("\n\n")
    }

    private fun endsWithBreakHyphen(text: CharSequence): Boolean =
        text.length >= 2 && (text.last() == '-' || text.last() == '\u00AD') && text[text.length - 2].isLetter()

    private fun edgeLines(page: String): List<String> {
        val lines = page.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 2 * EDGE_LINES) return emptyList()
        return lines.take(EDGE_LINES) + lines.takeLast(EDGE_LINES)
    }

    private fun key(line: String) = spaces.replace(digits.replace(line.trim(), "#"), " ").lowercase()
}
