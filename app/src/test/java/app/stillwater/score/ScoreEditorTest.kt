package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreEditorTest {
    private fun editor() = ScoreEditor(AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n|C D E F|G A B c|c4|]").musicXml)

    @Test fun `nothing changes without a selection`() {
        val e = editor()
        val before = e.xml
        e.stepPitch(1)
        assertEquals(before, e.xml)
        assertFalse(e.isDirty)
    }

    @Test fun `edits change the selected note and undo and redo step through them`() {
        val e = editor()
        e.select(1) // D4
        e.stepPitch(1)
        assertEquals('E', e.selectedNote()!!.step)
        e.setAccidental(-1)
        assertEquals(-1, e.selectedNote()!!.alter)
        assertTrue(e.isDirty)
        e.undo()
        assertEquals(0, e.selectedNote()!!.alter)
        e.undo()
        assertEquals('D', e.selectedNote()!!.step)
        assertFalse(e.isDirty)
        e.redo()
        assertEquals('E', e.selectedNote()!!.step)
    }

    @Test fun `insert selects the new note, delete leaves a rest, and rest toggles back to the previous pitch`() {
        val e = editor()
        e.select(5) // A4 in measure 2
        e.insertAfter()
        assertEquals(6, e.selected)
        assertEquals(listOf("Measure 2 adds up to 5 beats instead of 4 beats"), e.problems())
        e.delete()
        assertTrue(e.selectedNote()!!.isRest)
        e.toggleRest()
        assertEquals('A', e.selectedNote()!!.step) // the note before it
    }

    @Test fun `lengths and dots, and saving clears the dirty flag`() {
        val e = editor()
        e.select(0)
        e.setLength("eighth", 1)
        assertEquals("eighth", e.selectedNote()!!.type)
        assertEquals(1, e.selectedNote()!!.dots)
        e.markSaved()
        assertFalse(e.isDirty)
        assertTrue(e.canUndo)
    }

    @Test fun `an index outside the score selects nothing`() {
        val e = editor()
        e.select(99)
        assertNull(e.selected)
    }

    @Test fun `the viewer selects by position, so numbering can't drift`() {
        val e = editor()
        assertTrue(e.selectAt(1, 0.5)) // measure 2, third beat: B4
        assertEquals('B', e.selectedNote()!!.step)
        assertFalse(e.selectAt(1, 0.3))
        assertEquals('B', e.selectedNote()!!.step)
    }

    @Test fun `measure editing moves the selection sensibly, and settings are one undo step`() {
        val e = editor()
        e.select(4) // first note of measure 2
        e.insertMeasure(after = false)
        assertEquals(1, e.selectedNote()!!.measure)
        assertTrue(e.selectedNote()!!.isRest)
        e.deleteMeasure()
        assertEquals('G', e.selectedNote()!!.step) // back to the old measure 2
        val before = e.settings()
        e.setSettings(before.copy(title = "New", tempo = 80))
        assertEquals("New", e.settings().title)
        e.undo()
        assertEquals(before.title, e.settings().title)
    }

    @Test fun `note properties go through the editor`() {
        val e = editor()
        e.select(0)
        e.setPitch('G', 5, null)
        e.setTie(true)
        e.setArticulation(Articulation.ACCENT, true)
        e.setDynamic("f")
        val n = e.selectedNote()!!
        assertEquals('G', n.step); assertEquals(5, n.octave)
        assertTrue(n.tiedToNext)
        assertEquals(setOf(Articulation.ACCENT), n.articulations)
        assertEquals("f", n.dynamic)
    }
}
