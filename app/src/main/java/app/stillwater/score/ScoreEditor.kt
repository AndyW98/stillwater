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

    // ---- #73: properties, measures and settings ----

    fun settings(): ScoreSettings = MusicXmlScore.parse(xml).settings()
    fun setSettings(new: ScoreSettings) = editAny { it.setSettings(new) }

    fun setPitch(step: Char, octave: Int, alter: Int?) = edit { s, i -> s.setPitch(i, step, octave, alter); i }
    fun setTie(on: Boolean) = edit { s, i -> s.setTie(i, on); i }
    fun setArticulation(a: Articulation, on: Boolean) = edit { s, i -> s.setArticulation(i, a, on); i }
    fun setDynamic(dynamic: String?) = edit { s, i -> s.setDynamic(i, dynamic); i }
    fun insertBefore() = edit { s, i -> s.insertBefore(i) }

    /** The selected note's measure (0-based), its count, and its barline and repeats. */
    fun measure(): Int? = selectedNote()?.measure
    fun measureCount(): Int = MusicXmlScore.parse(xml).measureCount
    fun barline(): Barline? = measure()?.let { MusicXmlScore.parse(xml).barlineOfMeasure(it) }
    fun repeats(): Pair<Boolean, Boolean>? = measure()?.let { MusicXmlScore.parse(xml).repeatsOf(it) }

    /** Adds a measure before or after the selected note's and selects its rest. */
    fun insertMeasure(after: Boolean) = edit { s, i ->
        val m = s.insertMeasure(s.notes()[i].measure, after)
        s.notes().first { it.measure == m }.index
    }

    /** Deletes the selected note's measure; the selection moves to the next measure (or the last). */
    fun deleteMeasure() = edit { s, i ->
        val m = s.notes()[i].measure
        if (s.measureCount <= 1) return@edit i
        s.deleteMeasure(m)
        val notes = s.notes()
        (notes.firstOrNull { it.measure == m } ?: notes.lastOrNull())?.index ?: 0
    }

    fun setKeyHere(fifths: Int, minor: Boolean) = edit { s, i -> s.setKeyFrom(s.notes()[i].measure, fifths, minor); i }
    fun setTimeHere(beats: Int, beatType: Int) = edit { s, i -> s.setTimeFrom(s.notes()[i].measure, beats, beatType); i }
    fun setClefHere(clef: Clef) = edit { s, i -> s.setClefFrom(s.notes()[i].measure, clef); i }
    fun setBarline(b: Barline) = edit { s, i -> s.setBarline(s.notes()[i].measure, b); i }
    fun setRepeat(start: Boolean, on: Boolean) = edit { s, i -> s.setRepeat(s.notes()[i].measure, start, on); i }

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

    /** An edit that needs no selection (score settings). */
    private fun editAny(change: (MusicXmlScore) -> Unit) {
        val score = MusicXmlScore.parse(xml)
        change(score)
        val next = score.toXml()
        if (next == xml) return
        undo.addLast(xml to selected)
        redo.clear()
        xml = next
    }

    private fun step(from: ArrayDeque<Pair<String, Int?>>, to: ArrayDeque<Pair<String, Int?>>) {
        val (text, sel) = from.removeLastOrNull() ?: return
        to.addLast(xml to selected)
        xml = text
        selected = sel
    }
}
