package app.stillwater.score

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How precisely a measure can be followed on the original page (#75). [NOTE]: each note's position is known.
 * [MEASURE]: the measure's span on its line is known, its notes aren't. [LINE]: only the line it is on. [NONE]: not
 * on any line that was found.
 */
@Serializable
enum class Tracking { NOTE, MEASURE, LINE, NONE }

/**
 * Where the music of a converted score is on its original pages (#75): page → line (the staff geometry
 * [StaffFinder] found) → measures (x span) → notes (x, onset). Made while converting, with no extra AI requests,
 * and kept inside the MusicXML it belongs to ([embed]/[extract]). Coordinates are pixels of the page image the
 * conversion read ([MapPage.w] × [MapPage.h]); viewers scale them to whatever size they draw the page.
 */
@Serializable
data class ScoreMap(
    @SerialName("v") val version: Int = VERSION,
    val pages: List<MapPage>,
    /** One per MusicXML measure, in order. */
    val measures: List<MapMeasure>,
    /** Optional measure-level locations for the other printed staves in the same systems. */
    val staves: List<MapStaff> = emptyList(),
) {
    companion object {
        const val VERSION = 1
        private const val FIELD = "stillwater-score-map"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(text: String): ScoreMap? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
        fun encode(map: ScoreMap): String = json.encodeToString(serializer(), map)

        /**
         * [xml] with [map] stored in its `<identification>` as a `<miscellaneous-field>` (valid MusicXML that other
         * apps ignore). Kept there, the map travels with the file into backups and versions and is deleted with it.
         */
        fun embed(xml: String, map: ScoreMap): String {
            val field = "<miscellaneous><miscellaneous-field name=\"$FIELD\">${escape(encode(map))}</miscellaneous-field></miscellaneous>"
            val cleaned = xml.replace(Regex("""<miscellaneous-field name="$FIELD">.*?</miscellaneous-field>""", RegexOption.DOT_MATCHES_ALL), "")
                .replace("<miscellaneous></miscellaneous>", "")
            val close = cleaned.indexOf("</identification>")
            return if (close >= 0) cleaned.substring(0, close) + field + cleaned.substring(close)
            else {
                val partList = cleaned.indexOf("<part-list")
                if (partList < 0) cleaned else cleaned.substring(0, partList) + "<identification>$field</identification>\n  " + cleaned.substring(partList)
            }
        }

        /** The map stored in [xml] by [embed]; null when there is none or it can't be read. */
        fun extract(xml: String): ScoreMap? {
            val m = Regex("""<miscellaneous-field name="$FIELD">(.*?)</miscellaneous-field>""", RegexOption.DOT_MATCHES_ALL).find(xml) ?: return null
            return decode(unescape(m.groupValues[1]))
        }

        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&apos;", "'").replace("&amp;", "&")

        /** Each measure's notes and rests as onsets (in 48ths of a quarter), so an edit that changes them is noticed. */
        fun shapes(score: MusicXmlScore): List<String> {
            val notes = score.notes().groupBy { it.measure }
            return List(score.measureTimes().size) { m ->
                notes[m].orEmpty().joinToString(",") { "${(it.onset * 192).roundToInt()}${if (it.isRest) "r" else "n"}" }
            }
        }
    }
}

/** One page of the source: its size and the lines (staves) found on it, top to bottom. */
@Serializable
data class MapPage(val page: Int, val w: Int, val h: Int, val lines: List<MapLine>)

/** A staff's geometry, as [Staff]: from x0 to x1, centre y = c0 + c1·x + c2·x², lines [gap] apart. */
@Serializable
data class MapLine(val x0: Int, val x1: Int, val c0: Double, val c1: Double, val c2: Double, val gap: Double) {
    fun centreAt(x: Double) = c0 + c1 * x + c2 * x * x

    companion object {
        fun of(s: Staff) = MapLine(s.x0, s.x1, s.c0, s.c1, s.c2, s.gap)
    }
}

/** Measure-level geometry for a staff other than the top reference. */
@Serializable
data class MapStaff(val part: Int, val staff: Int, val measures: List<MapMeasure>)

/**
 * One MusicXML measure on the page: on line [line] of page [page] (-1: on no line found), from x [start] to [end]
 * (page pixels; null at [Tracking.LINE] or below), with [notes] placed when [level] is [Tracking.NOTE]. [shape] is
 * what the measure held when mapped ([ScoreMap.shapes]).
 */
@Serializable
data class MapMeasure(
    val page: Int,
    val line: Int,
    val level: Tracking,
    val start: Double? = null,
    val end: Double? = null,
    val notes: List<MapNote> = emptyList(),
    val shape: String = "",
)

/**
 * A note or rest at [onset] (whole notes into its measure) at page x [x]. [head] is its notehead's height in half
 * line gaps above the bottom staff line when one was found ([exact]); rests and unmatched notes are placed between
 * found notes by onset.
 */
@Serializable
data class MapNote(val onset: Double, val x: Double, val head: Int? = null, val exact: Boolean = false)

/** A point as a fraction of the page's width and height. */
data class PagePoint(val x: Float, val y: Float)

/**
 * Something to draw over page [page]: a [CURSOR] is a line from [points] 0 to 1 across the staff; the boxes are
 * four corners (they follow a tilted line).
 */
data class PageMarker(val page: Int, val kind: Kind, val points: List<PagePoint>) {
    enum class Kind { CURSOR, NOTE, MEASURE, LINE }
}

/** Cursor (a thin line at the current note) or note highlight (a soft box over it); or nothing drawn. */
enum class TrackingMode { OFF, CURSOR, HIGHLIGHT }

/**
 * A [ScoreMap] checked against the score as it is now (it may have been edited since it was converted, #72/#73):
 * where each measure is on the page and what to draw while playing.
 *
 * The rules, so the page never points at the wrong note:
 * - The score has a different number of measures from the map: measures can't be matched, so nothing is tracked.
 * - A measure whose notes changed since conversion drops from note level to its measure's span.
 * - A cursor or note box only for [Tracking.NOTE] measures; a box over the measure at [Tracking.MEASURE]; a box over
 *   the whole line at [Tracking.LINE].
 */
class PlayAlong(val map: ScoreMap, private val score: MusicXmlScore) {
    internal fun forStaff(part: Int, staff: Int, noteTracking: Boolean): PlayAlong {
        val reference = part == 0 && staff == 1
        if (reference && noteTracking) return this
        val mappedStaff = map.staves.firstOrNull { it.part == part && it.staff == staff && it.measures.size == measureCount }
        val active = when {
            reference -> map.measures.map(MapMeasure::byMeasure)
            mappedStaff != null -> mappedStaff.measures.map(MapMeasure::byMeasure)
            // The shared bar can still turn to the right page, but the location on it is unknown.
            else -> map.measures.map { MapMeasure(it.page, -1, Tracking.NONE) }
        }
        return PlayAlong(map.copy(measures = active), score)
    }

    private val times = score.measureTimes()

    /** False when the score's measures no longer match the map (see [reason]). */
    val available: Boolean = times.size == map.measures.size

    /** Why tracking isn't available, for the person. */
    val reason: String? = if (available) null else
        "The MusicXML has been edited so its measures no longer match the page. Convert the page again to follow it."

    /** Each measure's tracking now. */
    val levels: List<Tracking> = if (!available) List(map.measures.size) { Tracking.NONE } else {
        val shapes = ScoreMap.shapes(score)
        map.measures.mapIndexed { i, m ->
            if (m.level == Tracking.NOTE && m.shape != shapes[i]) Tracking.MEASURE else m.level
        }
    }

    val measureCount: Int get() = map.measures.size

    /** The page measure [index] is on; null when unknown. */
    fun pageOf(index: Int): Int? = map.measures.getOrNull(index)?.page?.takeIf { it >= 0 }

    /** How many lines measure [index]'s page has, and which it is on (-1: none). */
    fun lineOf(index: Int): Int = map.measures.getOrNull(index)?.line ?: -1

    /** How far down its page measure [index]'s line is (0..1), for turning pages; null when not on a found line. */
    fun lineY(index: Int): Float? {
        val m = map.measures.getOrNull(index) ?: return null
        val page = map.pages.firstOrNull { it.page == m.page } ?: return null
        val line = page.lines.getOrNull(m.line) ?: return null
        return (line.centreAt((line.x0 + line.x1) / 2.0) / max(1, page.h)).toFloat().coerceIn(0f, 1f)
    }

    /** Where measure [index] is, as a box (measure span, or the whole line), to show where playback will start. */
    fun measureMarker(index: Int): PageMarker? {
        if (!available) return null
        val m = map.measures.getOrNull(index) ?: return null
        val page = map.pages.firstOrNull { it.page == m.page } ?: return null
        val line = page.lines.getOrNull(m.line) ?: return null
        return when (levels[index]) {
            Tracking.NOTE, Tracking.MEASURE -> box(page, line, m.start!!, m.end!!, PageMarker.Kind.MEASURE)
            Tracking.LINE -> box(page, line, line.x0.toDouble(), line.x1.toDouble(), PageMarker.Kind.LINE)
            Tracking.NONE -> null
        }
    }

    /**
     * What to draw [wholes] whole notes into measure [index] (the playback position, moving smoothly between notes),
     * in [mode]. Null draws nothing.
     */
    fun marker(index: Int, wholes: Double, mode: TrackingMode): PageMarker? {
        if (mode == TrackingMode.OFF || !available) return null
        val m = map.measures.getOrNull(index) ?: return null
        if (levels[index] != Tracking.NOTE) return measureMarker(index)
        val page = map.pages.firstOrNull { it.page == m.page } ?: return null
        val line = page.lines.getOrNull(m.line) ?: return null
        val notes = m.notes
        if (notes.isEmpty()) return measureMarker(index)
        val length = times.getOrNull(index)?.wholes ?: return measureMarker(index)
        val i = notes.indexOfLast { it.onset <= wholes + 1e-9 }.coerceAtLeast(0)
        val current = notes[i]
        if (mode == TrackingMode.HIGHLIGHT) {
            val head = current.head
            return if (current.exact && head != null) noteBox(page, line, current.x, head)
            else cursor(page, line, current.x)
        }
        // Glides from this note towards the next one (or the measure's end) as the note sounds.
        val nextOnset = notes.getOrNull(i + 1)?.onset ?: length
        val nextX = notes.getOrNull(i + 1)?.x ?: m.end!!
        val span = nextOnset - current.onset
        val f = if (span <= 1e-9) 0.0 else ((wholes - current.onset) / span).coerceIn(0.0, 1.0)
        return cursor(page, line, current.x + (nextX - current.x) * f)
    }

    /** The measure tapped at ([fx], [fy]) (fractions of page [page]), where the map knows its span; else null. */
    fun measureAt(page: Int, fx: Float, fy: Float): Int? {
        if (!available) return null
        val p = map.pages.firstOrNull { it.page == page } ?: return null
        val x = fx.toDouble() * p.w
        val y = fy.toDouble() * p.h
        val line = p.lines.indices.firstOrNull { l ->
            val s = p.lines[l]
            x >= s.x0 && x <= s.x1 && abs(y - s.centreAt(x)) <= s.gap * 4
        } ?: return null
        return map.measures.indices.firstOrNull { i ->
            val m = map.measures[i]
            m.page == page && m.line == line && levels[i].let { it == Tracking.NOTE || it == Tracking.MEASURE } &&
                x >= m.start!! && x <= m.end!!
        }
    }

    /** A mapped notehead chooses its onset. The surrounding bar still chooses the downbeat. */
    fun positionAt(page: Int, fx: Float, fy: Float): Pair<Int, Double>? {
        val index = measureAt(page, fx, fy) ?: return null
        val measure = map.measures[index]
        val p = map.pages.first { it.page == page }
        val line = p.lines[measure.line]
        val hit = if (levels[index] == Tracking.NOTE) measure.notes.firstOrNull { note ->
            val head = note.head
            if (!note.exact || head == null) false else {
                val bounds = noteBox(p, line, note.x, head).points
                fx in bounds[0].x..bounds[1].x && fy in bounds[0].y..bounds[2].y
            }
        } else null
        return index to (hit?.onset ?: 0.0)
    }

    /** How much of the score can be followed note by note, by measure, by line, or not at all (for the person). */
    fun summary(): Map<Tracking, Int> = levels.groupingBy { it }.eachCount()

    private fun box(page: MapPage, line: MapLine, from: Double, to: Double, kind: PageMarker.Kind): PageMarker {
        val h = line.gap * 3
        return PageMarker(page.page, kind, listOf(
            pt(page, from, line.centreAt(from) - h), pt(page, to, line.centreAt(to) - h),
            pt(page, to, line.centreAt(to) + h), pt(page, from, line.centreAt(from) + h),
        ))
    }

    private fun cursor(page: MapPage, line: MapLine, x: Double): PageMarker {
        val c = line.centreAt(x)
        return PageMarker(page.page, PageMarker.Kind.CURSOR, listOf(pt(page, x, c - line.gap * 2.6), pt(page, x, c + line.gap * 2.6)))
    }

    private fun noteBox(page: MapPage, line: MapLine, x: Double, head: Int): PageMarker {
        val y = line.centreAt(x) + line.gap * 2 - head * line.gap / 2
        val rx = line.gap * 0.95
        val ry = line.gap * 0.75
        return PageMarker(page.page, PageMarker.Kind.NOTE, listOf(
            pt(page, x - rx, y - ry), pt(page, x + rx, y - ry), pt(page, x + rx, y + ry), pt(page, x - rx, y + ry),
        ))
    }

    private fun pt(page: MapPage, x: Double, y: Double) =
        PagePoint((x / max(1, page.w)).toFloat(), (min(max(y, 0.0), page.h.toDouble()) / max(1, page.h)).toFloat())
}

/** A location from a secondary staff or a reference line without reliable per-note identity. */
internal fun MapMeasure.byMeasure(): MapMeasure =
    if (level == Tracking.NOTE) copy(level = Tracking.MEASURE, notes = emptyList()) else this
