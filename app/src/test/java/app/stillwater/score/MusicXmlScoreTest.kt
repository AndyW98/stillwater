package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicXmlScoreTest {
    /** A draft as the converter writes it: G major, 4/4, divisions 48. */
    private fun draft(abc: String = "T:Etude\nL:1/4\nM:4/4\nK:G\n|G A B c|d4|]") =
        MusicXmlScore.parse(AbcToMusicXml.convert(abc).musicXml)

    @Test fun `notes are listed in order with pitch, key alter and length`() {
        val notes = draft().notes()
        assertEquals(5, notes.size)
        assertEquals(ScoreNote(0, 0, false, 'G', 4, 0, "quarter", 0, wholes = 0.25), notes[0])
        assertEquals('d', notes[4].step!!.lowercaseChar())
        assertEquals(1, notes[4].measure)
        assertEquals("whole", notes[4].type)
    }

    @Test fun `stepping a pitch follows the scale, crosses octaves and takes the key's accidental`() {
        val s = draft()
        s.stepPitch(1, 1) // A4 → B4
        assertEquals('B', s.notes()[1].step)
        s.stepPitch(3, 1) // C5 → D5
        s.stepPitch(0, -1) // G4 → F#4 (F is sharp in G major)
        assertEquals('F', s.notes()[0].step)
        assertEquals(1, s.notes()[0].alter)
        val low = MusicXmlScore.parse(AbcToMusicXml.convert("L:1/4\nM:1/4\nK:C\nC|").musicXml)
        low.stepPitch(0, -1) // C4 → B3
        assertEquals('B', low.notes()[0].step)
        assertEquals(3, low.notes()[0].octave)
    }

    @Test fun `accidentals are written, and clearing one goes back to the key`() {
        val s = draft()
        s.setAccidental(2, -1) // B4 → Bb4
        assertEquals(-1, s.notes()[2].alter)
        assertTrue(s.toXml().contains("<accidental>flat</accidental>"))
        s.setAccidental(2, null)
        assertEquals(0, s.notes()[2].alter)
        assertTrue(!s.toXml().contains("<accidental>"))
        s.setAccidental(0, 0) // G natural, written
        assertTrue(s.toXml().contains("<accidental>natural</accidental>"))
    }

    @Test fun `changing a length keeps duration, type and dots consistent`() {
        val s = draft("L:1/4\nM:4/4\nK:G\n|G A B c|d e f g|a4|]")
        s.setLength(4, "eighth", 1) // dotted eighth = 36 at divisions 48, in the middle measure
        val xml = s.toXml()
        assertTrue(xml, xml.contains("<duration>36</duration>"))
        assertEquals("eighth", s.notes()[4].type)
        assertEquals(1, s.notes()[4].dots)
        // The middle measure now adds up to 3 3/4 beats instead of 4 (a short first measure would be a pickup).
        assertEquals(listOf("Measure 2 adds up to 15/4 beats instead of 4 beats"), s.measureProblems())
    }

    @Test fun `a length the divisions can't express raises divisions without changing other notes`() {
        val s = MusicXmlScore.parse(AbcToMusicXml.convert("L:1/4\nM:2/4\nK:C\nC D|E F|G A|").musicXml)
        s.setLength(2, "64th", 2) // a double-dotted 64th needs finer divisions than 48 per quarter
        val again = MusicXmlScore.parse(s.toXml())
        assertEquals("64th", again.notes()[2].type)
        assertEquals(2, again.notes()[2].dots)
        assertEquals("quarter", again.notes()[3].type)
        // Measure 2: a double-dotted 64th (7/256 of a whole) + a quarter = 71/64 beats, measured exactly.
        assertEquals(listOf("Measure 2 adds up to 71/64 beats instead of 2 beats"), again.measureProblems())
    }

    @Test fun `deleting a note leaves a rest of the same length, and a rest can become a note`() {
        val s = draft()
        s.toRest(1)
        assertTrue(s.notes()[1].isRest)
        assertTrue(s.measureProblems().isEmpty())
        s.toNote(1, 'E', 5)
        assertEquals('E', s.notes()[1].step)
        assertEquals(5, s.notes()[1].octave)
    }

    @Test fun `inserting copies the note after it and the measure check notices`() {
        val s = draft()
        assertEquals(1, s.insertAfter(0))
        assertEquals(6, s.notes().size)
        assertEquals('G', s.notes()[1].step)
        assertEquals(listOf("Measure 1 adds up to 5 beats instead of 4 beats"), s.measureProblems())
    }

    @Test fun `edits round-trip through text and keep what Stillwater doesn't edit`() {
        val xml = AbcToMusicXml.convert("T:Etude\nL:1/4\nM:4/4\nK:G\n|:G A B c:|").musicXml
        val s = MusicXmlScore.parse(xml)
        s.stepPitch(0, 1)
        val out = s.toXml()
        assertTrue(out.contains("<repeat direction=\"forward\"/>"))
        assertTrue(out.contains("<work-title>Etude</work-title>"))
        assertTrue(out.contains("DOCTYPE score-partwise"))
        assertEquals('A', MusicXmlScore.parse(out).notes()[0].step)
    }

    @Test fun `each note knows where it starts in its measure, and a position finds it`() {
        val s = draft("L:1/8\nM:3/4\nK:C\n|C2 D E F2|(3GAB c4|]")
        val notes = s.notes()
        assertEquals(listOf(0.0, 0.25, 0.375, 0.5), notes.filter { it.measure == 0 }.map { it.onset })
        // Triplet eighths: each a third of a quarter (1/12 of a whole).
        assertEquals(1.0 / 12, notes[5].onset, 1e-9)
        assertEquals(1, s.indexAt(0, 0.25))
        assertEquals(6, s.indexAt(1, 1.0 / 6))
        assertEquals(null, s.indexAt(0, 0.1))
    }
}
