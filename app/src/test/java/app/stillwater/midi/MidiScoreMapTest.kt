package app.stillwater.midi

import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PlayedBars
import app.stillwater.score.ScoreTransposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a score's MIDI is in the written music (#102): exact across repeats and tempo changes, or not claimed at all. */
class MidiScoreMapTest {
    private fun note(step: String, quarters: Int = 1) =
        "<note><pitch><step>$step</step><octave>4</octave></pitch><duration>$quarters</duration><voice>1</voice></note>"
    private fun tempo(bpm: Int) = "<direction><direction-type><words>x</words></direction-type><sound tempo=\"$bpm\"/></direction>"
    private fun score(vararg measures: String) = MusicXmlScore.parse(
        "<score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>Oboe</part-name></score-part></part-list><part id=\"P1\">" +
            measures.withIndex().joinToString("") { (m, body) ->
                "<measure number=\"${m + 1}\">${if (m == 0) "<attributes><divisions>1</divisions></attributes>" else ""}$body</measure>"
            } + "</part></score-partwise>",
    )
    private val end = "<barline location=\"right\"><repeat direction=\"backward\"/></barline>"

    /** The bytes as the library holds them, read back. */
    private fun midi(score: MusicXmlScore, t: ScoreTransposition = ScoreTransposition()) =
        MidiParser.parse(MidiWriter.write(ScoreToMidi.convert(score, t).file))
    private fun map(score: MusicXmlScore) = checkNotNull(MidiScoreMap.verified(midi(score), score))

    /** Bar 1 at 60, bar 2 at 120, both played twice, then bar 3. */
    private val piece = score(
        tempo(60) + note("C") + note("D") + note("E", 2), tempo(120) + note("F", 4) + end, note("G", 4),
    )

    @Test fun `the place follows tempo changes and repeats`() {
        val map = map(piece)
        assertEquals(0 to 0.0, map.positionAt(0))
        assertEquals(0 to 0.25, map.positionAt(1_000_000))
        assertEquals("half way through a beat", 0 to 0.375, map.positionAt(1_500_000))
        assertEquals("a bar line belongs to the new bar", 1 to 0.0, map.positionAt(4_000_000))
        assertEquals("twice the speed", 1 to 0.25, map.positionAt(4_500_000))
        assertEquals("the repeat", 0 to 0.0, map.positionAt(6_000_000))
        assertEquals(2 to 0.0, map.positionAt(12_000_000))
        assertNull("after the last bar", map.positionAt(14_000_000))
    }

    @Test fun `a written place is the closest time it is played`() {
        val map = map(piece)
        assertEquals(1_000_000L, map.microsAt(0, 0.25))
        assertEquals(7_000_000L, map.microsAt(0, 0.25, near = 8_000_000))
        assertEquals(12_000_000L, map.microsAt(2, 0.0))
        assertNull("no such bar", map.microsAt(9, 0.0))
    }

    @Test fun `the bars come in played order, and a loop goes back to where it starts`() {
        val map = map(piece)
        val all = listOf(0, 1, 0, 1, 2)
        assertEquals(PlayedBars(all, 0), map.barsAt(0))
        assertEquals("the second time through", PlayedBars(all, 3), map.barsAt(10_000_000))
        assertNull("after the last bar", map.barsAt(14_000_000))
        val loop = 4_000_000L until 10_000_000L // bar 2, then bar 1 again
        assertEquals(PlayedBars(listOf(0, 1, 0), 1, loopTo = 1), map.barsAt(4_000_000, loop))
        assertEquals("the last moment of the loop", PlayedBars(listOf(0, 1, 0), 2, loopTo = 1), map.barsAt(9_999_000, loop))
        assertEquals("a loop to the end", PlayedBars(all, 4, loopTo = 2), map.barsAt(12_000_000, 6_000_000L until 14_000_000L))
        assertEquals("past the loop, on to the end", PlayedBars(all, 4), map.barsAt(12_000_000, loop))
    }

    @Test fun `every note is found again at its own time, triplets included`() {
        val triplets = MusicXmlScore.parse(
            "<score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>Oboe</part-name></score-part></part-list><part id=\"P1\">" +
                (1..40).joinToString("") { m ->
                    "<measure number=\"$m\">" + (if (m == 1) "<attributes><divisions>7</divisions></attributes>${tempo(97)}" else "") +
                        (1..28).joinToString("") { note("ABCDEFG"[it % 7].toString()) } + "</measure>"
                } + "</part></score-partwise>",
        )
        val map = map(triplets)
        for (m in 0 until 40) for (n in 0 until 28) {
            val (measure, onset) = map.positionAt(map.microsAt(m, n / 28.0, near = Long.MAX_VALUE / 2)!!)!!
            assertEquals(m, measure)
            assertEquals(n / 28.0, onset, 1e-3)
        }
    }

    @Test fun `a changed score isn't claimed to match`() {
        val made = midi(piece)
        fun matches(vararg measures: String) = MidiScoreMap.verified(made, score(*measures)) != null
        assertEquals("the same music", true, matches(tempo(60) + note("C") + note("D") + note("E", 2), tempo(120) + note("F", 4) + end, note("G", 4)))
        assertEquals("a pitch", false, matches(tempo(60) + note("C") + note("C") + note("E", 2), tempo(120) + note("F", 4) + end, note("G", 4)))
        assertEquals("a rhythm", false, matches(tempo(60) + note("C") + note("D", 2) + note("E"), tempo(120) + note("F", 4) + end, note("G", 4)))
        assertEquals("a repeat", false, matches(tempo(60) + note("C") + note("D") + note("E", 2), tempo(120) + note("F", 4), note("G", 4)))
        assertEquals("a tempo", false, matches(tempo(70) + note("C") + note("D") + note("E", 2), tempo(120) + note("F", 4) + end, note("G", 4)))
        assertEquals("a bar more", false, matches(tempo(60) + note("C") + note("D") + note("E", 2), tempo(120) + note("F", 4) + end, note("G", 4), note("G", 4)))
    }

    @Test fun `playing in another key keeps the place`() {
        val up = ScoreTransposition(adjustment = 3)
        assertNotNull(MidiScoreMap.verified(midi(piece, up), piece))
        assertNotNull(MidiScoreMap.verified(midi(piece), piece, up))
    }

    @Test fun `a MIDI file from elsewhere, or a damaged one, isn't claimed to match`() {
        assertNull(MidiScoreMap.verified(MidiParser.parse(app.stillwater.testing.MidiBytes.trio()), piece))
        assertNull(MidiScoreMap.verified(midi(piece).copy(warnings = listOf("Track 2 is damaged")), piece))
        assertNull("a score that has no MIDI", MidiScoreMap.verified(midi(piece), score("<note><rest/><duration>4</duration><voice>1</voice></note>")))
    }
}
