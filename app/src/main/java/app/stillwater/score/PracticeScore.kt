package app.stillwater.score

import org.w3c.dom.Element
import kotlin.math.max

/** A MusicXML voice, scoped to its part. A voice can move between staves. */
data class PracticeVoice(val part: Int, val voice: String)

data class PracticeVoiceChoice(val id: PracticeVoice, val label: String, val transposes: Boolean)

internal data class PracticeNote(
    val onset: Double,
    val wholes: Double,
    val midi: Int?,
    val transpose: Int,
    val chord: Boolean,
    val tieStart: Boolean,
    val tieStop: Boolean,
)

internal data class PracticeScore(
    val times: List<MeasureTime>,
    val choices: List<PracticeVoiceChoice>,
    val tracks: Map<PracticeVoice, Map<Int, List<PracticeNote>>>,
    /** The MusicXML staves (`<staff>`, 1-based) each voice is written on. */
    val staves: Map<PracticeVoice, Set<Int>> = emptyMap(),
) {
    val defaultVoice: PracticeVoice?
        get() = choices.firstOrNull { it.id == PracticeVoice(0, "1") }?.id ?: choices.firstOrNull()?.id

    /**
     * The voices that sound when the player hasn't chosen one (#112). A part written across more than one staff is
     * one instrument (a piano grand staff), so all of its voices sound together. Alternative parts are separate
     * parts, so only the first part — the top staff of each system — sounds. An explicit [voice] always wins.
     */
    fun focusVoices(voice: PracticeVoice? = null): Set<PracticeVoice> {
        voice?.takeIf { it in tracks }?.let { return setOf(it) }
        val first = defaultVoice ?: return emptySet()
        val samePart = tracks.keys.filter { it.part == first.part }
        val written = samePart.flatMap { staves[it].orEmpty() }.toSet()
        return if (written.size > 1) samePart.toSet() else setOf(first)
    }

    fun track(voice: PracticeVoice?): Map<Int, List<PracticeNote>> =
        voice?.let(tracks::get).orEmpty()
}

/** Playback reads the MusicXML time cursor. The editor continues to edit the reference part and voice. */
internal fun readPracticeScore(root: Element, measureCount: Int): PracticeScore {
    val parts = root.childElements("part")
    val partNames = root.child("part-list")?.childElements("score-part").orEmpty().associate {
        it.getAttribute("id") to it.childText("part-name").orEmpty()
    }
    val tracks = linkedMapOf<PracticeVoice, MutableMap<Int, MutableList<PracticeNote>>>()
    val staves = linkedMapOf<PracticeVoice, MutableSet<Int>>()
    val lengths = DoubleArray(measureCount)
    val meters = Array(measureCount) { 4 to 4 }

    for ((partIndex, part) in parts.withIndex()) {
        var divisions = 1.0
        var meter = 4 to 4
        val transposeByStaff = mutableMapOf<String, Int>()
        for ((measureIndex, measure) in part.childElements("measure").take(measureCount).withIndex()) {
            var cursor = 0.0
            var chordOnset = 0.0
            for (entry in measure.childElements()) {
                when (entry.tagName) {
                    "attributes" -> {
                        divisions = entry.childText("divisions")?.toDoubleOrNull()
                            ?.takeIf { it.isFinite() && it > 0 } ?: divisions
                        entry.child("time")?.let {
                            val beats = it.childText("beats")?.toIntOrNull()?.takeIf { n -> n > 0 } ?: meter.first
                            val type = it.childText("beat-type")?.toIntOrNull()?.takeIf { n -> n > 0 } ?: meter.second
                            meter = beats to type
                        }
                        for (transpose in entry.childElements("transpose")) {
                            val chromatic = transpose.childText("chromatic")?.toIntOrNull() ?: 0
                            val octaves = transpose.childText("octave-change")?.toIntOrNull() ?: 0
                            transposeByStaff[transpose.getAttribute("number")] = chromatic + 12 * octaves
                        }
                    }
                    "backup" -> cursor = max(0.0, cursor - entry.wholes(divisions))
                    "forward" -> cursor += entry.wholes(divisions)
                    "note" -> {
                        if (entry.child("grace") != null) continue
                        val length = entry.wholes(divisions)
                        if (length <= 0) continue
                        val chord = entry.child("chord") != null
                        if (!chord) chordOnset = cursor
                        // A cue note takes its time in the voice but isn't part of it: it doesn't sound.
                        if (entry.child("cue") != null) { if (!chord) cursor += length; continue }
                        val voice = PracticeVoice(partIndex, entry.childText("voice").orEmpty().ifBlank { "1" })
                        staves.getOrPut(voice) { linkedSetOf() } += entry.childText("staff")?.toIntOrNull() ?: 1
                        val staff = entry.childText("staff") ?: "1"
                        val transpose = transposeByStaff[staff] ?: transposeByStaff[""] ?: 0
                        val ties = entry.childElements("tie").map { it.getAttribute("type") }
                        tracks.getOrPut(voice, ::linkedMapOf).getOrPut(measureIndex, ::mutableListOf).add(
                            PracticeNote(chordOnset, length, entry.midi(), transpose, chord, "start" in ties, "stop" in ties),
                        )
                        if (!chord) cursor += length
                        lengths[measureIndex] = max(lengths[measureIndex], chordOnset + length)
                    }
                }
                lengths[measureIndex] = max(lengths[measureIndex], cursor)
            }
            if (partIndex == 0) meters[measureIndex] = meter
        }
    }

    val choices = tracks.entries.groupBy { it.key.part }.flatMap { (partIndex, voices) ->
        val title = partNames[parts[partIndex].getAttribute("id")].orEmpty().ifBlank { "Part ${partIndex + 1}" }
        // A part across several staves is named by staff; a single-staff part keeps its voice names.
        val partStaves = voices.flatMap { (id, _) -> staves[id].orEmpty() }.toSet()
        voices.map { (id, notes) ->
            val staff = staves[id].orEmpty()
            val label = when {
                voices.size == 1 -> title
                partStaves.size > 1 && staff.size == 1 -> "$title · Staff ${staff.first()}"
                else -> "$title · Voice ${id.voice}"
            }
            PracticeVoiceChoice(id, label, notes.values.any { bar -> bar.any { it.transpose != 0 && it.midi != null } })
        }
    }
    val times = meters.mapIndexed { i, (beats, type) ->
        MeasureTime(beats, type, lengths[i].takeIf { it > 0 } ?: beats.toDouble() / type)
    }
    return PracticeScore(times, choices, tracks.mapValues { (_, measures) ->
        measures.mapValues { (_, notes) -> notes.sortedBy { it.onset } }
    }, staves.mapValues { (_, numbers) -> numbers.toSet() })
}

private fun Element.wholes(divisions: Double): Double =
    childText("duration")?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.div(4 * divisions) ?: 0.0

private fun Element.midi(): Int? {
    val pitch = child("pitch") ?: return null
    val semitone = when (pitch.childText("step")) {
        "C" -> 0
        "D" -> 2
        "E" -> 4
        "F" -> 5
        "G" -> 7
        "A" -> 9
        "B" -> 11
        else -> return null
    }
    val octave = pitch.childText("octave")?.toIntOrNull()?.takeIf { it in 0..9 } ?: return null
    val alter = pitch.childText("alter")?.toDoubleOrNull()?.toInt() ?: 0
    return (12 * (octave + 1) + semitone + alter).takeIf { it in 0..127 }
}
