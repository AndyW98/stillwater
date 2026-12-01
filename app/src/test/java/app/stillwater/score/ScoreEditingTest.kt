package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #73: score settings, note properties and measure editing, each surviving a save (text round trip). */
class ScoreEditingTest {
    private fun score(abc: String = "T:Etude\nL:1/4\nM:4/4\nK:G\n|G A B c|d e f g|a4|]") =
        MusicXmlScore.parse(AbcToMusicXml.convert(abc).musicXml)

    private fun MusicXmlScore.reloaded() = MusicXmlScore.parse(toXml())

    @Test fun `settings read back what the converter wrote`() {
        val s = score().settings()
        assertEquals("Etude", s.title)
        assertEquals(1, s.fifths)
        assertEquals(4, s.beats)
        assertEquals(Clef.TREBLE, s.clef)
        assertEquals(Transposition.CONCERT, s.transposition)
        assertEquals(null, s.tempo)
    }

    @Test fun `title, composer, instrument, transposition and tempo are written and read back`() {
        val s = score()
        s.setSettings(s.settings().copy(title = "Rose Etude 3", composer = "C. Rose", instrument = "Clarinet in B♭",
            transposition = Transposition.B_FLAT, tempo = 96))
        val back = s.reloaded().settings()
        assertEquals("Rose Etude 3", back.title)
        assertEquals("C. Rose", back.composer)
        assertEquals("Clarinet in B♭", back.instrument)
        assertEquals(Transposition.B_FLAT, back.transposition)
        assertEquals(96, back.tempo)
        val xml = s.toXml()
        assertTrue(xml.contains("<diatonic>-1</diatonic><chromatic>-2</chromatic>"))
        assertTrue(xml.contains("<sound tempo=\"96\"/>"))
    }

    @Test fun `correcting a misread key re-spells unmarked notes, keeps written accidentals`() {
        val s = score("L:1/4\nM:4/4\nK:G\n|F ^F =F G|")
        // Written: F (sharp from key), ^F (explicit sharp), =F (explicit natural), G.
        s.setSettings(s.settings().copy(fifths = -1)) // the key was really F major
        val notes = s.reloaded().notes()
        assertEquals(0, notes[0].alter) // F follows F major (natural)
        assertEquals(1, notes[1].alter) // explicit sharp stays
        assertEquals(0, notes[2].alter)
        assertEquals(-1, MusicXmlScore.keyAlter('B', -1))
        assertEquals(-1, s.reloaded().settings().fifths)
    }

    @Test fun `time and clef change, and the measure check follows the new time`() {
        val s = score()
        s.setSettings(s.settings().copy(beats = 3, clef = Clef.BASS))
        val back = s.reloaded()
        assertEquals(3, back.settings().beats)
        assertEquals(Clef.BASS, back.settings().clef)
        assertTrue(back.measureProblems().any { it.startsWith("Measure 2 adds up to 4 beats instead of 3") })
    }

    @Test fun `pitch is set directly, with or without a written accidental`() {
        val s = score()
        s.setPitch(0, 'E', 5)
        assertEquals('E', s.notes()[0].step)
        assertEquals(5, s.notes()[0].octave)
        s.setPitch(0, 'C', 4, alter = 1)
        assertEquals(1, s.reloaded().notes()[0].alter)
        assertTrue(s.toXml().contains("<accidental>sharp</accidental>"))
    }

    @Test fun `ties join two notes and come off both`() {
        val s = score()
        s.setTie(0, true)
        val back = s.reloaded()
        assertTrue(back.notes()[0].tiedToNext)
        assertTrue(s.toXml().contains("<tie type=\"stop\"/>"))
        s.setTie(0, false)
        assertFalse(s.reloaded().notes()[0].tiedToNext)
        assertFalse(s.toXml().contains("<tie "))
        assertFalse(s.toXml().contains("<notations>"))
    }

    @Test fun `articulations, fermata and dynamics toggle`() {
        val s = score()
        s.setArticulation(1, Articulation.STACCATO, true)
        s.setArticulation(1, Articulation.FERMATA, true)
        s.setDynamic(1, "mf")
        val n = s.reloaded().notes()[1]
        assertEquals(setOf(Articulation.STACCATO, Articulation.FERMATA), n.articulations)
        assertEquals("mf", n.dynamic)
        s.setDynamic(1, "p")
        assertEquals("p", s.notes()[1].dynamic)
        s.setArticulation(1, Articulation.STACCATO, false)
        s.setArticulation(1, Articulation.FERMATA, false)
        s.setDynamic(1, null)
        val clean = s.reloaded().notes()[1]
        assertTrue(clean.articulations.isEmpty())
        assertEquals(null, clean.dynamic)
    }

    @Test fun `measures can be inserted and deleted, keeping the score's settings at the start`() {
        val s = score()
        assertEquals(3, s.measureCount)
        s.insertMeasure(0, after = false) // before the first: key/time move to the new first measure
        assertEquals(4, s.measureCount)
        val back = s.reloaded()
        assertEquals(1, back.settings().fifths)
        assertTrue(back.notes()[0].isRest)
        assertTrue(back.measureProblems().isEmpty())
        back.deleteMeasure(0)
        assertEquals(3, back.measureCount)
        assertEquals(1, back.reloaded().settings().fifths) // carried to the next measure
        assertTrue(back.toXml().contains("<measure number=\"3\">"))
        assertFalse(back.toXml().contains("<measure number=\"4\">"))
    }

    @Test fun `barlines and repeats are set per measure`() {
        val s = score()
        s.setBarline(2, Barline.DOUBLE)
        s.setRepeat(0, start = true, on = true)
        s.setRepeat(1, start = false, on = true)
        val back = s.reloaded()
        assertEquals(Barline.DOUBLE, back.barlineOfMeasure(2))
        assertEquals(true to false, back.repeatsOf(0))
        assertEquals(false to true, back.repeatsOf(1))
        s.setRepeat(0, start = true, on = false)
        s.setBarline(2, Barline.REGULAR)
        val clean = s.reloaded()
        assertEquals(false to false, clean.repeatsOf(0))
        assertEquals(Barline.REGULAR, clean.barlineOfMeasure(2))
        // An end repeat replaces a barline style rather than stacking two.
        s.setBarline(1, Barline.DOUBLE)
        assertEquals(1, Regex("<bar-style>").findAll(s.toXml().substringAfter("<measure number=\"2\">").substringBefore("</measure>")).count())
    }
}
