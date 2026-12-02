package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order the written measures are played in once repeats, endings and D.C./D.S. are followed (#76). */
class PlayOrderTest {
    private fun m(
        forward: Boolean = false, back: Boolean = false, times: Int = 2, endings: Set<Int>? = null, segno: String? = null,
        coda: String? = null, dc: Boolean = false, ds: String? = null, fine: Boolean = false, toCoda: String? = null,
    ) = MeasureMarks(forward, back, times, endings, segno, coda, dc, ds, fine, toCoda)

    private val plain = m()

    @Test fun `a score with no marks is played straight through`() {
        assertEquals(listOf(0, 1, 2, 3), PlayOrder.of(List(4) { plain }))
        assertEquals(emptyList<Int>(), PlayOrder.of(emptyList()))
    }

    @Test fun `a repeat plays its section twice`() {
        assertEquals(listOf(0, 1, 2, 1, 2, 3), PlayOrder.of(listOf(plain, m(forward = true), m(back = true), plain)))
    }

    @Test fun `a backward repeat with no forward one goes back to the start`() {
        assertEquals(listOf(0, 1, 0, 1, 2), PlayOrder.of(listOf(plain, m(back = true), plain)))
    }

    @Test fun `the times attribute sets how often a section is played`() {
        assertEquals(listOf(0, 0, 0, 1), PlayOrder.of(listOf(m(forward = true, back = true, times = 3), plain)))
    }

    @Test fun `two repeats in a row each go back to their own start`() {
        assertEquals(listOf(0, 1, 0, 1, 2, 3, 2, 3), PlayOrder.of(listOf(plain, m(back = true), plain, m(back = true))))
    }

    @Test fun `first and second endings play on their own pass`() {
        // |: 0 [1. 1 :| [2. 2 | 3
        val marks = listOf(m(forward = true), m(endings = setOf(1), back = true), m(endings = setOf(2)), plain)
        assertEquals(listOf(0, 1, 0, 2, 3), PlayOrder.of(marks))
    }

    @Test fun `an ending that spans several measures plays all of them`() {
        val marks = listOf(m(forward = true), m(endings = setOf(1)), m(endings = setOf(1), back = true), m(endings = setOf(2)), m(endings = setOf(2)), plain)
        assertEquals(listOf(0, 1, 2, 0, 3, 4, 5), PlayOrder.of(marks))
    }

    @Test fun `an ending numbered for both passes plays on both`() {
        val marks = listOf(m(forward = true), m(endings = setOf(1, 2), back = true), m(endings = setOf(3)), plain)
        // Two passes of the 1+2 ending, then the repeat is over: the 3rd ending is only for a third pass.
        assertEquals(listOf(0, 1, 0, 1, 3), PlayOrder.of(marks))
    }

    @Test fun `three endings on a section played three times`() {
        val marks = listOf(
            m(forward = true), m(endings = setOf(1), back = true, times = 3), m(endings = setOf(2), back = true, times = 3), m(endings = setOf(3)), plain,
        )
        assertEquals(listOf(0, 1, 0, 2, 0, 3, 4), PlayOrder.of(marks))
    }

    @Test fun `nested repeats play the inner one every time round`() {
        val marks = listOf(m(forward = true), m(forward = true), m(back = true), m(back = true))
        assertEquals(listOf(0, 1, 2, 1, 2, 3, 0, 1, 2, 1, 2, 3), PlayOrder.of(marks))
    }

    @Test fun `D C al Fine goes back to the start and stops at the Fine`() {
        val marks = listOf(plain, m(fine = true), plain, m(dc = true))
        assertEquals(listOf(0, 1, 2, 3, 0, 1), PlayOrder.of(marks))
    }

    @Test fun `D C al Fine with no Fine plays on to the end of the piece`() {
        assertEquals(listOf(0, 1, 2, 0, 1, 2), PlayOrder.of(listOf(plain, plain, m(dc = true))))
    }

    @Test fun `D S al Coda goes to the segno, then jumps to the coda at To Coda`() {
        // 0 intro, 1 segno, 2 To Coda, 3 D.S., 4 coda, 5 end
        val marks = listOf(plain, m(segno = "s"), m(toCoda = "c"), m(ds = "s"), m(coda = "c"), plain)
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 4, 5), PlayOrder.of(marks))
    }

    @Test fun `To Coda is ignored on the first time through`() {
        val marks = listOf(m(segno = "s"), m(toCoda = "c"), m(ds = "s"), m(coda = "c"))
        assertEquals(listOf(0, 1, 2, 0, 1, 3), PlayOrder.of(marks))
    }

    @Test fun `D S al Fine plays the return without its repeats`() {
        // |: segno 0, 1 :|, 2 D.S., 3 Fine (after the D.S. bar)
        val marks = listOf(m(forward = true, segno = "s"), m(back = true), m(ds = "s"), m(fine = true))
        assertEquals(listOf(0, 1, 0, 1, 2, 0, 1, 2, 3), PlayOrder.of(marks))
    }

    @Test fun `a D C takes the last ending on the way back and repeats only once`() {
        // |: 0 [1. 1 :| [2. 2 | 3 D.C.
        val marks = listOf(m(forward = true), m(endings = setOf(1), back = true), m(endings = setOf(2)), m(dc = true))
        assertEquals(listOf(0, 1, 0, 2, 3, 0, 2, 3), PlayOrder.of(marks))
    }

    @Test fun `a repeat and a D C on the same bar finish the repeat first`() {
        val marks = listOf(plain, m(back = true, dc = true))
        assertEquals(listOf(0, 1, 0, 1, 0, 1), PlayOrder.of(marks))
    }

    @Test fun `a jump with no target is ignored, and the piece still ends`() {
        assertEquals(listOf(0, 1, 2), PlayOrder.of(listOf(plain, m(ds = "nowhere"), plain)))
        assertEquals(listOf(0, 1), PlayOrder.of(listOf(plain, m(toCoda = "c", fine = true))))
    }

    @Test fun `a D S label that matches no segno falls back to the only segno`() {
        assertEquals(listOf(0, 1, 2, 1, 2), PlayOrder.of(listOf(plain, m(segno = ""), m(ds = "segno"))))
    }

    // ---- reading the marks from MusicXML ----

    private fun score(vararg bodies: String): MusicXmlScore {
        val body = bodies.mapIndexed { i, b ->
            val attrs = if (i == 0) "<attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>" else ""
            "<measure number=\"${i + 1}\">$attrs$b<note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration></note></measure>"
        }.joinToString("")
        return MusicXmlScore.parse(
            "<?xml version=\"1.0\"?><score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>X</part-name></score-part>" +
                "</part-list><part id=\"P1\">$body</part></score-partwise>",
        )
    }

    private fun bar(loc: String, inner: String) = "<barline location=\"$loc\">$inner</barline>"

    @Test fun `repeat barlines and endings are read from the MusicXML`() {
        val s = score(
            bar("left", "<repeat direction=\"forward\"/>"),
            bar("left", "<ending number=\"1\" type=\"start\"/>") + bar("right", "<ending number=\"1\" type=\"stop\"/><repeat direction=\"backward\"/>"),
            "<barline location=\"left\"><ending number=\"2\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"2\" type=\"discontinue\"/></barline>",
            "",
        )
        val marks = s.measureMarks()
        assertEquals(MeasureMarks(forward = true), marks[0])
        assertEquals(MeasureMarks(backward = true, endings = setOf(1)), marks[1])
        assertEquals(MeasureMarks(endings = setOf(2)), marks[2])
        assertEquals(MeasureMarks(), marks[3])
        assertEquals(listOf(0, 1, 0, 2, 3), PlayOrder.of(s))
    }

    @Test fun `an ending numbered 1 and 2, or 1-2, belongs to both passes`() {
        for (number in listOf("1, 2", "1-2", "1,2")) {
            val s = score("", "<barline location=\"left\"><ending number=\"$number\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"$number\" type=\"stop\"/></barline>")
            assertEquals(number, setOf(1, 2), s.measureMarks()[1].endings)
        }
    }

    @Test fun `a written repeat times attribute is read`() {
        val s = score(bar("right", "<repeat direction=\"backward\" times=\"3\"/>"))
        assertEquals(listOf(0, 0, 0), PlayOrder.of(s))
    }

    @Test fun `D S and Coda signs and jumps are read from sound elements`() {
        val s = score(
            "",
            "<direction><direction-type><segno/></direction-type><sound segno=\"segno\"/></direction>",
            "<direction><direction-type><words>To Coda</words></direction-type><sound tocoda=\"coda\"/></direction>",
            "<direction><direction-type><words>D.S. al Coda</words></direction-type><sound dalsegno=\"segno\"/></direction>",
            "<direction><direction-type><coda/></direction-type><sound coda=\"coda\"/></direction>",
        )
        val marks = s.measureMarks()
        assertEquals("segno", marks[1].segno)
        assertEquals("coda", marks[2].toCoda)
        assertEquals("segno", marks[3].dalSegno)
        assertEquals("coda", marks[4].coda)
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 4), PlayOrder.of(s))
    }

    @Test fun `D C al Fine is read from dacapo and fine attributes`() {
        val s = score("", "<direction><sound fine=\"yes\"/></direction>", "<direction><sound dacapo=\"yes\"/></direction>")
        assertEquals(listOf(0, 1, 2, 0, 1), PlayOrder.of(s))
    }

    @Test fun `a tempo sound element is not a jump`() {
        val s = score("<direction><sound tempo=\"90\"/></direction>", "")
        assertEquals(listOf(0, 1), PlayOrder.of(s))
        assertEquals(false, ScorePlayback.hasJumps(s))
    }
}
