package app.stillwater.score

/**
 * What one measure says about the order the music is played in (#76), read from the MusicXML.
 * Segno and coda labels are the `segno` / `coda` attribute of `<sound>`; a sign with no label is "".
 */
data class MeasureMarks(
    /** A forward repeat barline at the start of the measure. */
    val forward: Boolean = false,
    /** A backward repeat barline at its end; [times] is how often the section is played in all (default 2). */
    val backward: Boolean = false,
    val times: Int = 2,
    /** The 1st/2nd ending (volta) numbers this measure belongs to; null outside any ending. */
    val endings: Set<Int>? = null,
    /** A segno sign here: where a D.S. jumps to. */
    val segno: String? = null,
    /** The coda sign a "To Coda" jump lands on. */
    val coda: String? = null,
    /** At the end: D.C. (jump to the start). */
    val daCapo: Boolean = false,
    /** At the end: D.S. (jump to the segno with this label). */
    val dalSegno: String? = null,
    /** At the end: Fine, where the piece stops after a D.C. or D.S. */
    val fine: Boolean = false,
    /** At the end: "To Coda", jump to the coda with this label once a D.C. or D.S. has been taken. */
    val toCoda: String? = null,
)

/**
 * The order the written measures are played in once repeats and jumps are followed (#76): a list of 0-based measure
 * numbers, one per measure played, so a measure that is repeated appears more than once. Pure logic over
 * [MeasureMarks]. Elsewhere "the position" is the written measure at an index of this list.
 *
 * Rules:
 * - `:|` goes back to the last `|:` (or the start, or the previous `:|`) and plays the section
 *   [MeasureMarks.times] times in all.
 * - A measure in a 1st/2nd ending plays only on the pass its number names; past the last number, the last ending plays.
 * - D.C. / D.S. are taken once, at the end of the measure they are on (after any repeat there has finished). The
 *   return is played without repeats and with the last ending; Fine stops it, and a To Coda jumps to the coda.
 * - A jump that finds no target (a D.S. with no segno) is ignored.
 */
object PlayOrder {
    private const val LIMIT = 100_000

    fun of(score: MusicXmlScore): List<Int> = of(score.measureMarks())

    fun of(marks: List<MeasureMarks>): List<Int> {
        val n = marks.size
        if (marks.none { it != MeasureMarks() }) return List(n) { it }
        val lastEnding = marks.mapNotNull { it.endings }.flatten().maxOrNull()
        fun segnoAt(label: String?) = marks.indexOfFirst { it.segno != null && it.segno == label }.takeIf { it >= 0 }
            ?: marks.indexOfFirst { it.segno != null }.takeIf { it >= 0 }
        fun codaAt(label: String?) = marks.indexOfFirst { it.coda != null && it.coda == label }.takeIf { it >= 0 }
            ?: marks.indexOfFirst { it.coda != null }.takeIf { it >= 0 }

        class Section(val start: Int, var pass: Int)
        val out = ArrayList<Int>()
        val sections = ArrayList<Section>().apply { add(Section(0, 1)) } // the start of the piece, if no |: comes first
        var lastPass = 1 // the pass of the section that just ended, for endings that follow its end
        var useLast = false
        var returned = false // a D.C. or D.S. has been taken: no repeats, last ending
        var jumpTaken = false
        fun endSection(at: Int) {
            lastPass = sections.last().pass
            useLast = true
            sections.removeAt(sections.lastIndex)
            if (sections.isEmpty()) sections += Section(at + 1, 1)
        }
        var i = 0
        while (i < n && out.size < LIMIT) {
            val m = marks[i]
            if (m.forward && !returned && sections.last().start != i) { sections += Section(i, 1); useLast = false }
            val ending = m.endings
            if (ending == null) useLast = false
            val pass = when {
                returned -> Int.MAX_VALUE
                useLast -> lastPass
                else -> sections.last().pass
            }
            if (ending != null && !(pass in ending || (lastEnding != null && pass > lastEnding && lastEnding in ending))) { i++; continue }
            out += i
            var next = i + 1
            if (!returned && m.backward) {
                val section = sections.last()
                if (!useLast && section.pass < m.times) { section.pass++; i = section.start; continue }
                endSection(i)
            } else if (!returned && ending != null && marks.getOrNull(i + 1)?.endings != ending) {
                endSection(i) // the last measure of an ending that doesn't repeat: the section is over
            }
            when {
                returned && m.fine -> break
                returned && m.toCoda != null && codaAt(m.toCoda) != null -> next = codaAt(m.toCoda)!!
                !jumpTaken && m.daCapo -> { jumpTaken = true; returned = true; next = 0 }
                !jumpTaken && m.dalSegno != null && segnoAt(m.dalSegno) != null -> { jumpTaken = true; returned = true; next = segnoAt(m.dalSegno)!! }
            }
            i = next
        }
        return out
    }
}
