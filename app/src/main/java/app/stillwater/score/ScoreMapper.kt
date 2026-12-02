package app.stillwater.score

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A bar line found in a straightened line, from column [left] to [right] (double bars and repeats are one). */
internal data class FoundBar(val left: Double, val right: Double)

/**
 * A notehead found in a straightened line at column [x]; [steps] are its heights in half line gaps above the bottom
 * staff line (more than one for a chord).
 */
internal data class FoundHead(val x: Double, val steps: List<Int>)

/** What [ScoreMapper.detect] found in one straightened line. */
internal data class LineSymbols(val bars: List<FoundBar>, val heads: List<FoundHead>)

/** One line read during conversion: on page [page], staff [line] there, with what was found in it. */
internal class LineScan(val page: Int, val line: Int, val staff: Staff, val symbols: LineSymbols)

/**
 * Builds the [ScoreMap] while converting (#75): finds bar lines and noteheads in each straightened line and matches
 * them to the MusicXML measures and notes that came from that line. Pure image arithmetic, no AI.
 *
 * Bar lines are vertical strokes from the top staff line to the bottom one with no notehead at either end (a stem
 * that happens to span the staff has one). Noteheads are filled or ring-shaped blobs on a line or space, with the
 * staff lines removed first; stacked heads count as one (chords keep their first note in ABC).
 *
 * Confidence rules (a line that isn't trustworthy says so rather than guessing):
 * - Bar lines split the line into segments (slivers under 2.5 gaps aren't measures). Segments that can be left out
 *   (the clef area before a repeat sign, an empty tail) are tried; the arrangement where most measures' notehead
 *   counts match their notes wins. Fewer segments than measures, more than two extra, a tie between arrangements, or
 *   fewer than half the measures matching: the whole line is [Tracking.LINE].
 * - A measure whose notehead count matches its pitched notes is [Tracking.NOTE] if every head's height agrees (within
 *   a step, after the line's common offset, so the clef doesn't matter) with its note's pitch, and at least three
 *   quarters of the line's matched heads do. Rests sit evenly between the notes around them. Otherwise it is
 *   [Tracking.MEASURE] and its notes are spaced by onset between its bar lines.
 * - The first measure of a line may show extra "heads" from the clef, key or time signature: they're dropped from the
 *   left, and the measure stays at note level only when they're clearly apart from the music and it has at least
 *   three notes to confirm the pitches. Its span starts at the line's start.
 *
 * On the #50 bench (8 pieces, clean renders and simulated phone photos) every note placed at note level was within
 * half a notehead of where it is printed; see docs/developer/architecture.md for the fallback rates.
 */
object ScoreMapper {
    /** Darker than this (on a page cleaned by [PageCleanup]) is ink. */
    private const val INK = 160

    /**
     * Finds bar lines and noteheads in a [line] straightened by [StaffFinder.straighten]: its staff lines are level,
     * [gap] apart, centred on row [centre].
     */
    internal fun detect(line: GrayImage, gap: Double, centre: Double): LineSymbols {
        val w = line.width
        val h = line.height
        if (w < 4 || h < 4 || gap < 2) return LineSymbols(emptyList(), emptyList())
        // A photo's thin lines are blurred lighter: ink is anything well darker than paper, judged by how dark the
        // middle staff line is here.
        val y0 = max(0, (centre - gap * 0.3).roundToInt())
        val y1 = min(h - 1, (centre + gap * 0.3).roundToInt())
        val darkest = if (y1 < y0) INK else (0 until w).map { x -> (y0..y1).minOf { line[x, it] } }.sorted()[w / 2]
        val threshold = max(INK, min(215, (darkest + 255) / 2))
        val sym = BooleanArray(w * h) { line.pixels[it] < threshold }
        removeStaffLines(sym, w, h, gap, centre)
        val strokes = strokes(sym, w, h, gap, centre)
        val allHeads = heads(sym, w, h, gap, centre)
        val bottom = centre + 2 * gap
        // A stem has a notehead at one of its ends; a bar line has none beside it.
        val real = strokes.filter { s ->
            allHeads.none { head ->
                min(abs(head.x - s.first), abs(head.x - s.last)) <= gap * 0.95 &&
                    head.steps.any { k -> val y = bottom - k * gap / 2; abs(y - s.top) <= gap * 0.75 || abs(y - s.bottom) <= gap * 0.75 }
            }
        }
        val bars = ArrayList<FoundBar>()
        for (s in real) {
            val last = bars.lastOrNull()
            if (last != null && s.first - last.right <= gap * 1.6) bars[bars.lastIndex] = last.copy(right = s.last.toDouble())
            else bars += FoundBar(s.first.toDouble(), s.last.toDouble())
        }
        val heads = allHeads.filter { hd -> bars.none { hd.x + gap * 0.3 >= it.left && hd.x - gap * 0.3 <= it.right } }
        return LineSymbols(bars, heads)
    }

    /** A vertical stroke spanning the staff (a bar line or a long stem), columns [first]..[last], rows [top]..[bottom]. */
    private class Stroke(val first: Int, val last: Int, val top: Int, val bottom: Int)

    /** Clears thin vertical runs of ink that sit on a staff or ledger line, leaving the symbols that cross them. */
    private fun removeStaffLines(sym: BooleanArray, w: Int, h: Int, gap: Double, centre: Double): Int {
        // How thick the staff lines are here (a photo's are blurred thicker): the usual run of ink on the middle line.
        val runs = ArrayList<Int>()
        val near0 = max(0, (centre - gap * 0.3).roundToInt())
        val near1 = min(h - 1, (centre + gap * 0.3).roundToInt())
        for (x in 0 until w) {
            val at = (near0..near1).firstOrNull { sym[it * w + x] } ?: continue
            var a = at
            while (a > 0 && sym[(a - 1) * w + x] && at - a < gap / 2) a--
            var b = at
            while (b < h - 1 && sym[(b + 1) * w + x] && b - at < gap / 2) b++
            runs += b - a + 1
        }
        val lineThickness = if (runs.isEmpty()) 2 else runs.sorted()[runs.size / 2]
        val thin = max(3.0, max(gap * 0.25, lineThickness * 1.5))
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                if (!sym[y * w + x]) { y++; continue }
                val start = y
                while (y < h && sym[y * w + x]) y++
                if (y - start <= thin) {
                    val mid = (start + y - 1) / 2.0
                    val k = ((mid - centre) / gap).roundToInt()
                    if (k in -7..7 && abs(mid - (centre + k * gap)) <= max(1.5, gap * 0.15)) for (yy in start until y) sym[yy * w + x] = false
                }
            }
        }
        return lineThickness
    }

    /** Vertical strokes that span the staff from its top line to its bottom line and end near them. */
    private fun strokes(sym: BooleanArray, w: Int, h: Int, gap: Double, centre: Double): List<Stroke> {
        val top = centre - 2 * gap
        val bottom = centre + 2 * gap
        val must0 = max(0, (top + gap * 0.3).roundToInt())
        val must1 = min(h - 1, (bottom - gap * 0.3).roundToInt())
        if (must1 <= must0) return emptyList()
        val candidate = BooleanArray(w)
        val runTop = IntArray(w)
        val runBottom = IntArray(w)
        // A photo's blur can break a bar line for a pixel or two.
        val allowedBreaks = max(1, ((must1 - must0) * 0.06).roundToInt())
        for (x in 0 until w) {
            if ((must0..must1).count { !sym[it * w + x] } > allowedBreaks) continue
            var a = must0
            while (a > 0 && sym[(a - 1) * w + x]) a--
            var b = must1
            while (b < h - 1 && sym[(b + 1) * w + x]) b++
            candidate[x] = a >= top - gap * 0.8 && b <= bottom + gap * 0.8
            runTop[x] = a
            runBottom[x] = b
        }
        val strokes = ArrayList<Stroke>()
        var x = 0
        while (x < w) {
            if (!candidate[x]) { x++; continue }
            val start = x
            while (x < w && (candidate[x] || (x + 1 < w && candidate[x + 1]))) x++
            val cols = (start until x).filter { candidate[it] }
            if (x - start <= gap * 1.4) strokes += Stroke(start, x - 1, cols.minOf { runTop[it] }, cols.maxOf { runBottom[it] })
        }
        return strokes
    }


    private fun heads(sym: BooleanArray, w: Int, h: Int, gap: Double, centre: Double): List<FoundHead> {
        val sum = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                if (sym[y * w + x]) row++
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        fun frac(x0d: Double, y0d: Double, x1d: Double, y1d: Double): Double {
            val x0 = x0d.roundToInt().coerceIn(0, w)
            val x1 = x1d.roundToInt().coerceIn(0, w)
            val y0 = y0d.roundToInt().coerceIn(0, h)
            val y1 = y1d.roundToInt().coerceIn(0, h)
            val area = (x1 - x0) * (y1 - y0)
            if (area <= 0) return 0.0
            val n = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]
            return n.toDouble() / area
        }
        val bottom = centre + 2 * gap
        val hw = gap * 0.55
        val hh = gap * 0.4
        class Cand(val x: Int, val k: Int, val score: Double)
        val cands = ArrayList<Cand>()
        for (k in -8..16) {
            val y = bottom - k * gap / 2
            if (y - hh < 0 || y + hh > h) continue
            for (x in hw.roundToInt() until (w - hw).roundToInt()) {
                val fill = frac(x - hw, y - hh, x + hw, y + hh)
                val score = when {
                    fill >= 0.72 -> {
                        // A beam carries on sideways; a notehead stops.
                        val left = frac(x - hw - gap * 0.5, y - gap * 0.2, x - hw - gap * 0.1, y + gap * 0.2)
                        val right = frac(x + hw + gap * 0.1, y - gap * 0.2, x + hw + gap * 0.5, y + gap * 0.2)
                        if (min(left, right) > 0.5) 0.0 else fill
                    }
                    fill >= 0.3 -> {
                        // A hollow (half or whole) head: an empty middle inside a closed ring.
                        val middle = frac(x - gap * 0.2, y - gap * 0.12, x + gap * 0.2, y + gap * 0.12)
                        val walls = min(frac(x - hw, y - gap * 0.2, x - hw + gap * 0.3, y + gap * 0.2),
                            frac(x + hw - gap * 0.3, y - gap * 0.2, x + hw, y + gap * 0.2))
                        val caps = min(frac(x - gap * 0.3, y - gap * 0.5, x + gap * 0.3, y - gap * 0.25),
                            frac(x - gap * 0.3, y + gap * 0.25, x + gap * 0.3, y + gap * 0.5))
                        // Accidentals have long strokes above and below; a head has at most a stem at one side.
                        val above = frac(x - gap * 0.45, y - gap * 1.2, x + gap * 0.45, y - gap * 0.7)
                        val below = frac(x - gap * 0.45, y + gap * 0.7, x + gap * 0.45, y + gap * 1.2)
                        if (middle < 0.15 && walls > 0.4 && caps > 0.3 && max(above, below) < 0.25) 0.7 else 0.0
                    }
                    else -> 0.0
                }
                if (score > 0) cands += Cand(x, k, score)
            }
        }
        // Strongest first; one head per spot.
        val kept = ArrayList<Cand>()
        for (c in cands.sortedByDescending { it.score }) {
            if (kept.none { abs(it.x - c.x) < gap * 0.9 && abs(it.k - c.k) <= 1 }) kept += c
        }
        // Heads stacked at one x are a chord.
        val heads = ArrayList<FoundHead>()
        for (c in kept.sortedBy { it.x }) {
            val last = heads.lastOrNull()
            if (last != null && c.x - last.x < gap * 0.6) heads[heads.lastIndex] = FoundHead(last.x, (last.steps + c.k).sorted())
            else heads += FoundHead(c.x.toDouble(), listOf(c.k))
        }
        return heads
    }

    /**
     * Builds the map. [pages] are the converted pages; [lines] holds, per line of music sent to the model (in order),
     * its scan (null for a page read whole) and its page; [ranges] the MusicXML measures each line became
     * ([AbcConversion.lines]).
     */
    internal fun build(pages: List<MapPage>, lines: List<Pair<Int, LineScan?>>, ranges: List<IntRange>, score: MusicXmlScore): ScoreMap {
        val times = score.measureTimes()
        val notes = score.notes().groupBy { it.measure }
        val shapes = ScoreMap.shapes(score)
        val out = MutableList(times.size) { i -> MapMeasure(-1, -1, Tracking.NONE, shape = shapes[i]) }
        lines.forEachIndexed { li, (page, scan) ->
            val range = ranges.getOrNull(li) ?: return@forEachIndexed
            val inRange = range.filter { it in out.indices }
            if (inRange.isEmpty()) return@forEachIndexed
            if (scan == null) {
                inRange.forEach { out[it] = out[it].copy(page = page) }
                return@forEachIndexed
            }
            val placed = placeLine(scan, inRange.map { m -> notes[m].orEmpty() to times[m].wholes })
            inRange.forEachIndexed { j, m ->
                out[m] = placed[j].copy(page = scan.page, line = scan.line, shape = shapes[m])
            }
        }
        return ScoreMap(pages = pages, measures = out)
    }

    /** Places one line's measures ([measures]: each one's notes and length) on it. */
    private fun placeLine(scan: LineScan, measures: List<Pair<List<ScoreNote>, Double>>): List<MapMeasure> {
        val sym = scan.symbols
        val gap = scan.staff.gap
        val width = (scan.staff.x1 - scan.staff.x0).toDouble()
        val lineLevel = List(measures.size) { MapMeasure(scan.page, scan.line, Tracking.LINE) }

        // Segments between bar lines; a sliver before the first or after the last is no measure.
        val edges = ArrayList<Pair<Double, Double>>()
        var from = 0.0
        for (b in sym.bars) { edges += from to b.left; from = b.right }
        edges += from to width
        val segs = edges.filterIndexed { i, (a, b) ->
            val inner = sym.heads.count { it.x in a..b }
            when {
                b - a < gap * 2.5 -> false
                i == edges.lastIndex && inner == 0 -> false
                else -> true
            }
        }
        val expected = measures.map { (ns, _) -> ns.count { !it.isRest } }
        val m = measures.size
        val extra = segs.size - m
        if (m == 0 || extra < 0 || extra > 2) return lineLevel
        fun headsIn(s: Pair<Double, Double>) = sym.heads.filter { it.x > s.first && it.x < s.second }

        // Which run of segments are the measures: the one where most head counts match.
        fun matches(offset: Int): Int = (0 until m).count { j ->
            val n = headsIn(segs[offset + j]).size
            if (offset + j == 0) n >= expected[j] && n - expected[j] <= 6 else n == expected[j]
        }
        val options = (0..extra).filter { o ->
            // Left-out segments other than the first (the clef area) must be empty-ish.
            (0 until o).all { it == 0 || headsIn(segs[it]).size <= 2 } &&
                (o + m until segs.size).all { headsIn(segs[it]).size <= 2 }
        }
        if (options.isEmpty()) return lineLevel
        val scored = options.map { it to matches(it) }
        val best = scored.maxOf { it.second }
        val winners = scored.filter { it.second == best }
        // Too few measures agree with what was found: the bar lines can't be trusted either.
        if (winners.size > 1 || best * 2 < m) return lineLevel
        val offset = winners.single().first

        class Pair2(val head: FoundHead, val note: ScoreNote)
        val perMeasure = ArrayList<List<Pair2>?>()
        val spans = ArrayList<Pair<Double, Double>>()
        for (j in 0 until m) {
            val seg = segs[offset + j]
            var heads = headsIn(seg)
            val pitched = measures[j].first.filter { !it.isRest }
            // The clef, key and time signature are at the start of a line and can look like heads: drop the surplus
            // from the left, but only trust it note by note when a clear space separates it from the music and there
            // are enough notes for their pitches to confirm the match. (The span starts at the line's start.)
            var trusted = true
            if (offset + j == 0 && heads.size > expected[j]) {
                val dropped = heads.take(heads.size - expected[j])
                heads = heads.drop(dropped.size)
                trusted = pitched.size >= 3 && heads.isNotEmpty() && heads.first().x - dropped.last().x >= gap * 2
            }
            spans += seg
            perMeasure += if (trusted && heads.size == pitched.size) heads.zip(pitched) { hd, n -> Pair2(hd, n) } else null
        }

        // Heads' heights against the notes' pitches, after the line's common offset (whatever the clef).
        fun diatonic(n: ScoreNote) = (n.octave ?: 4) * 7 + "CDEFGAB".indexOf(n.step ?: 'C')
        val all = perMeasure.filterNotNull().flatten()
        val offsetSteps = all.map { it.head.steps.first() - diatonic(it.note) }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
        fun agrees(p: Pair2) = p.head.steps.any { abs(it - diatonic(p.note) - offsetSteps) <= 1 }
        val lineAgrees = all.isEmpty() || all.count(::agrees) >= all.size * 0.75

        val x0 = scan.staff.x0.toDouble()
        return (0 until m).map { j ->
            val (start, end) = spans[j]
            val (ns, length) = measures[j]
            val pairs = perMeasure[j]
            val noteLevel = pairs != null && lineAgrees && pairs.all(::agrees)
            if (!noteLevel) {
                MapMeasure(scan.page, scan.line, Tracking.MEASURE, x0 + start, x0 + end, ns.map { n ->
                    MapNote(n.onset, x0 + start + (end - start) * (0.08 + 0.84 * n.onset / max(length, 1e-9)))
                })
            } else {
                // Found heads where they are; each run of rests evenly between the notes (or bar lines) around it.
                val xs = DoubleArray(ns.size)
                var p = 0
                val steps = arrayOfNulls<Int>(ns.size)
                ns.forEachIndexed { i, n ->
                    if (!n.isRest) {
                        val pair = pairs!![p++]
                        xs[i] = pair.head.x
                        steps[i] = pair.head.steps.minBy { abs(it - diatonic(n) - offsetSteps) }
                    }
                }
                var i = 0
                while (i < ns.size) {
                    if (!ns[i].isRest) { i++; continue }
                    val first = i
                    while (i < ns.size && ns[i].isRest) i++
                    val left = if (first == 0) start else xs[first - 1]
                    val right = if (i == ns.size) end else xs[i]
                    val count = i - first
                    for (k in 0 until count) xs[first + k] = left + (right - left) * (k + 1) / (count + 1)
                }
                val placed = ns.mapIndexed { idx, n -> MapNote(n.onset, x0 + xs[idx], steps[idx], exact = !n.isRest) }
                MapMeasure(scan.page, scan.line, Tracking.NOTE, x0 + start, x0 + end, placed)
            }
        }
    }
}
