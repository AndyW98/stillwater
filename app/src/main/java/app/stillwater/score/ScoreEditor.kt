package app.stillwater.score

/**
 * The score viewer's editing state (#72): the MusicXML text on screen, the selected note, undo/redo and whether
 * there are unsaved changes. Every edit goes through [MusicXmlScore] and produces new text, which the viewer
 * re-renders. Pure Kotlin, so the buttons' behaviour is tested without a device.
 */
class ScoreEditor(original: String) {
    var xml: String = original
        private set
    var selected: Int? = null
        private set
    /** Saved text, for [isDirty]. */
    private var saved: String = original
    private val undo = ArrayDeque<Pair<String, Int?>>()
    private val redo = ArrayDeque<Pair<String, Int?>>()

    val isDirty: Boolean get() = xml != saved
    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun notes(): List<ScoreNote> = MusicXmlScore.parse(xml).notes()
    fun problems(): List<String> = MusicXmlScore.parse(xml).measureProblems()
    fun selectedNote(): ScoreNote? = selected?.let { i -> notes().getOrNull(i) }

    fun select(index: Int?) {
        selected = index?.takeIf { it in notes().indices }
    }

    /** Selects the note the viewer reports by position ([measure], [onset] in whole notes); false if none is there. */
    fun selectAt(measure: Int, onset: Double): Boolean {
        val i = MusicXmlScore.parse(xml).indexAt(measure, onset) ?: return false
        selected = i
        return true
    }

    fun stepPitch(by: Int) = edit { s, i -> s.stepPitch(i, by); i }
    fun setAccidental(alter: Int?) = edit { s, i -> s.setAccidental(i, alter); i }
    fun setLength(type: String, dots: Int) = edit { s, i -> s.setLength(i, type, dots); i }

    /** A note becomes a rest; a rest becomes a note at the previous note's pitch (or B4). */
    fun toggleRest() = edit { s, i ->
        val notes = s.notes()
        if (notes[i].isRest) {
            val before = notes.take(i).lastOrNull { !it.isRest }
            s.toNote(i, before?.step ?: 'B', before?.octave ?: 4)
        } else {
            s.toRest(i)
        }
        i
    }

    /** "Delete" keeps the measure's length: the note becomes a rest. */
    fun delete() = edit { s, i -> s.toRest(i); i }

    fun insertAfter() = edit { s, i -> s.insertAfter(i) }

    fun undo() = step(undo, redo)
    fun redo() = step(redo, undo)

    /** After saving a version: the current text is the new baseline. */
    fun markSaved() { saved = xml }

    private fun edit(change: (MusicXmlScore, Int) -> Int) {
        val i = selected ?: return
        val score = MusicXmlScore.parse(xml)
        val next = change(score, i)
        undo.addLast(xml to selected)
        redo.clear()
        xml = score.toXml()
        selected = next
    }

    private fun step(from: ArrayDeque<Pair<String, Int?>>, to: ArrayDeque<Pair<String, Int?>>) {
        val (text, sel) = from.removeLastOrNull() ?: return
        to.addLast(xml to selected)
        xml = text
        selected = sel
    }
}
