package app.stillwater.score

import org.w3c.dom.Element
import kotlin.math.max
import kotlin.math.roundToInt

/** A value that holds from [onset] whole notes into its measure. */
internal data class MarkAt<T>(val onset: Double, val value: T)

/** What a score says about how it sounds beyond its notes (#97), by written measure. */
internal class SoundMarks(
    /** Tempo changes in quarter notes per minute, in order, for the whole score. */
    val tempos: List<List<MarkAt<Double>>>,
    /** Per part: how hard notes are struck from each written dynamic on (MIDI velocity, 1..127). */
    private val dynamics: List<List<List<MarkAt<Int>>>>,
    val graceNotes: Int,
    val ornaments: Boolean,
    val microtones: Boolean,
) {
    /** The tempo in force where [measure] starts; null while none is written yet. */
    fun tempoAt(measure: Int): Double? = inForce(tempos, measure, 0.0)

    fun velocityAt(part: Int, measure: Int, onset: Double): Int = inForce(dynamics[part], measure, onset) ?: DEFAULT_VELOCITY

    private fun <T> inForce(marks: List<List<MarkAt<T>>>, measure: Int, onset: Double): T? {
        marks[measure].lastOrNull { it.onset <= onset + 1e-9 }?.let { return it.value }
        for (m in measure - 1 downTo 0) marks[m].lastOrNull()?.let { return it.value }
        return null
    }

    companion object {
        /** Mezzo-forte: what a note with no written dynamic gets. */
        const val DEFAULT_VELOCITY = 80
    }
}

private val VELOCITIES = mapOf(
    "pppppp" to 1, "ppppp" to 5, "pppp" to 10, "ppp" to 16, "pp" to 33, "p" to 49, "mp" to 64, "mf" to 80,
    "f" to 96, "ff" to 112, "fff" to 126, "ffff" to 127, "fffff" to 127, "ffffff" to 127,
)
private val BEAT_UNITS = mapOf("whole" to 4.0, "half" to 2.0, "quarter" to 1.0, "eighth" to 0.5, "16th" to 0.25, "32nd" to 0.125)
private val NUMBER = Regex("\\d+(\\.\\d+)?")

/** Tempos a MIDI file can hold; anything else in a file is a mistake. */
private val TEMPO_RANGE = 4.0..2000.0

internal fun readSoundMarks(root: Element, measureCount: Int): SoundMarks {
    val tempos = List(measureCount) { mutableListOf<MarkAt<Double>>() }
    val dynamics = mutableListOf<List<List<MarkAt<Int>>>>()
    var graceNotes = 0
    var ornaments = false
    var microtones = false
    for (part in root.childElements("part")) {
        val partDynamics = List(measureCount) { mutableListOf<MarkAt<Int>>() }
        dynamics += partDynamics
        var divisions = 1.0
        for ((m, measure) in part.childElements("measure").take(measureCount).withIndex()) {
            var cursor = 0.0
            fun offset(e: Element) = (e.childText("offset")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0) / (4 * divisions)
            fun sound(e: Element, at: Double): Boolean {
                val tempo = e.getAttribute("tempo").toDoubleOrNull()?.takeIf { it in TEMPO_RANGE }
                if (tempo != null) tempos[m] += MarkAt(at, tempo)
                // A percentage of the standard's forte, velocity 90.
                e.getAttribute("dynamics").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
                    ?.let { partDynamics[m] += MarkAt(at, (it * 0.9).roundToInt().coerceIn(1, 127)) }
                return tempo != null
            }
            for (entry in measure.childElements()) {
                when (entry.tagName) {
                    "attributes" -> divisions = entry.childText("divisions")?.toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it > 0 } ?: divisions
                    "backup" -> cursor = max(0.0, cursor - entry.wholes(divisions))
                    "forward" -> cursor += entry.wholes(divisions)
                    "sound" -> sound(entry, max(0.0, cursor + offset(entry)))
                    "direction" -> {
                        // A direction's offset only places what is drawn, unless the file says it moves the sound too.
                        val moves = entry.child("offset")?.getAttribute("sound") == "yes"
                        val at = max(0.0, cursor + if (moves) offset(entry) else 0.0)
                        val types = entry.childElements("direction-type")
                        types.firstNotNullOfOrNull { t -> t.child("dynamics")?.childElements()?.firstNotNullOfOrNull { VELOCITIES[it.tagName] } }
                            ?.let { partDynamics[m] += MarkAt(at, it) }
                        val sounded = entry.child("sound")?.let { sound(it, max(0.0, at + offset(it))) } == true
                        if (!sounded) types.firstNotNullOfOrNull { t -> t.child("metronome")?.quarterTempo() }?.let { tempos[m] += MarkAt(at, it) }
                    }
                    "note" -> {
                        if (entry.child("grace") != null) { graceNotes++; continue }
                        if (entry.child("chord") == null) cursor += entry.wholes(divisions)
                        if (entry.child("notations")?.childElements("ornaments").orEmpty().any { it.childElements().isNotEmpty() }) ornaments = true
                        if (entry.child("pitch")?.childText("alter")?.toDoubleOrNull()?.let { it % 1.0 != 0.0 } == true) microtones = true
                    }
                }
            }
            partDynamics[m].sortBy { it.onset }
        }
    }
    // Parts usually repeat the same tempo mark: the first part's wins.
    val merged = tempos.map { marks -> marks.sortedBy { it.onset }.distinctBy { it.onset } }
    return SoundMarks(merged, dynamics, graceNotes, ornaments, microtones)
}

/** "♩. = 60" as quarter notes per minute; null when it has no number (a metric modulation, say). */
private fun Element.quarterTempo(): Double? {
    val per = NUMBER.find(childText("per-minute") ?: return null)?.value?.toDoubleOrNull() ?: return null
    var unit = BEAT_UNITS[childText("beat-unit")] ?: return null
    var dot = unit
    repeat(childElements("beat-unit-dot").size) { dot /= 2; unit += dot }
    return (per * unit).takeIf { it in TEMPO_RANGE }
}
