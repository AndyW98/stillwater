package app.stillwater.score

import org.w3c.dom.Element
import kotlin.math.max

/** A MusicXML voice, scoped to its part. A voice can move between staves. */
data class PracticeVoice(val part: Int, val voice: String, val staff: Int? = null)

data class PracticeVoiceChoice(val id: PracticeVoice, val label: String, val transposes: Boolean)

internal data class PracticeNote(
    val onset: Double,
    val wholes: Double,
    val midi: Int?,
    val transpose: Int,
    val chord: Boolean,
    val tieStart: Boolean,
    val tieStop: Boolean,
    val staff: Int,
    /** Written as `<unpitched>` percussion; [midi] is then null. Practice playback leaves these silent. */
    val unpitched: Boolean = false,
    /** The General MIDI percussion key (0-based) the file names for an [unpitched] note, for MIDI export (#97). */
    val percussionKey: Int? = null,
)

internal data class PracticeScore(
    val times: List<MeasureTime>,
    val choices: List<PracticeVoiceChoice>,
    val tracks: Map<PracticeVoice, Map<Int, List<PracticeNote>>>,
    /** The MusicXML staves (`<staff>`, 1-based) each voice is written on. */
    val staves: Map<PracticeVoice, Set<Int>>,
    val partStaffCounts: List<Int>,
    val ensemble: Boolean,
    val alternatives: Boolean,
    /** Each part's instrument data as the file states it (#124). */
    val instruments: List<PartInstrument> = emptyList(),
) {
    val defaultVoice: PracticeVoice? = tracks.keys
        .minWithOrNull(compareBy<PracticeVoice> { it.part }
            .thenBy { staves[it]?.minOrNull() ?: 1 }
            .thenBy { it.voice != "1" })
    private val firstPartVoices = tracks.keys.filter { it.part == defaultVoice?.part }
    private val staffCount = defaultVoice?.let { partStaffCounts[it.part] } ?: 0
    val defaultGroupLabel: String? = when {
        ensemble && tracks.size > 1 -> "All parts"
        staffCount > 2 -> "All staves"
        staffCount > 1 -> "Both staves"
        else -> null
    }

    fun contains(voice: PracticeVoice): Boolean {
        val source = voice.copy(staff = null)
        return source in tracks && (voice.staff == null || voice.staff in staves[source].orEmpty())
    }

    /** The ungrouped top part is the practice line. A grand staff or a declared ensemble plays together. */
    fun focusVoices(voice: PracticeVoice? = null): Set<PracticeVoice> = when {
        voice != null && contains(voice) -> setOf(voice)
        ensemble -> tracks.keys
        staffCount > 1 -> firstPartVoices.toSet()
        else -> setOfNotNull(defaultVoice)
    }

    /** An explicit staff in a cross-staff voice replaces that track in the mix without duplicating pitches. */
    fun voicesForMix(focus: Set<PracticeVoice>): Set<PracticeVoice> {
        if (alternatives) return focus
        val chosen = focus.singleOrNull()?.takeIf { it.staff != null } ?: return tracks.keys
        val source = chosen.copy(staff = null)
        return tracks.keys.filterNot { it == source }.toSet() + staves[source].orEmpty().map { source.copy(staff = it) }
    }

    fun track(voice: PracticeVoice?): Map<Int, List<PracticeNote>> {
        if (voice == null) return emptyMap()
        val notes = tracks[voice.copy(staff = null)].orEmpty()
        return if (voice.staff == null) notes else notes.mapValues { (_, bar) -> bar.filter { it.staff == voice.staff } }
    }

}

/** Playback reads the MusicXML time cursor. The editor continues to edit the reference part and voice. */
internal fun readPracticeScore(root: Element, measureCount: Int): PracticeScore {
    val parts = root.childElements("part")
    val partNames = root.child("part-list")?.childElements("score-part").orEmpty().associate {
        it.getAttribute("id") to it.childText("part-name").orEmpty()
    }
    val percussionKeys = root.child("part-list")?.childElements("score-part").orEmpty().associate { part ->
        part.getAttribute("id") to part.childElements("midi-instrument").mapNotNull { instrument ->
            // MusicXML counts these from 1.
            instrument.childText("midi-unpitched")?.toIntOrNull()?.takeIf { it in 1..128 }?.let { instrument.getAttribute("id") to it - 1 }
        }.toMap()
    }
    val tracks = linkedMapOf<PracticeVoice, MutableMap<Int, MutableList<PracticeNote>>>()
    val staves = linkedMapOf<PracticeVoice, MutableSet<Int>>()
    val partStaffCounts = IntArray(parts.size) { 1 }
    val lengths = DoubleArray(measureCount)
    val meters = Array(measureCount) { 4 to 4 }

    for ((partIndex, part) in parts.withIndex()) {
        var divisions = 1.0
        var meter = 4 to 4
        val partKeys = percussionKeys[part.getAttribute("id")].orEmpty()
        val transposeByStaff = mutableMapOf<String, Int>()
        for ((measureIndex, measure) in part.childElements("measure").take(measureCount).withIndex()) {
            var cursor = 0.0
            var chordOnset = 0.0
            for (entry in measure.childElements()) {
                when (entry.tagName) {
                    "attributes" -> {
                        entry.childText("staves")?.toIntOrNull()?.let {
                            partStaffCounts[partIndex] = max(partStaffCounts[partIndex], it)
                        }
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
                        if (!chord) cursor += length
                        lengths[measureIndex] = max(lengths[measureIndex], chordOnset + length)
                        // A cue note takes its time in the voice but isn't part of it: it doesn't sound.
                        if (entry.child("cue") != null) continue
                        val voice = PracticeVoice(partIndex, entry.childText("voice").orEmpty().ifBlank { "1" })
                        val staff = entry.childText("staff")?.toIntOrNull()?.takeIf { it > 0 } ?: 1
                        partStaffCounts[partIndex] = max(partStaffCounts[partIndex], staff)
                        staves.getOrPut(voice) { linkedSetOf() } += staff
                        val transpose = transposeByStaff[staff.toString()] ?: transposeByStaff[""] ?: 0
                        val ties = entry.childElements("tie").map { it.getAttribute("type") }
                        val unpitched = entry.child("unpitched") != null
                        val instrument = entry.child("instrument")?.getAttribute("id")
                        val key = if (!unpitched) null else if (instrument == null) partKeys.values.singleOrNull() else partKeys[instrument]
                        tracks.getOrPut(voice, ::linkedMapOf).getOrPut(measureIndex, ::mutableListOf).add(
                            PracticeNote(
                                chordOnset, length, entry.midi(), transpose, chord, "start" in ties, "stop" in ties, staff, unpitched, key,
                            ),
                        )
                    }
                }
                lengths[measureIndex] = max(lengths[measureIndex], cursor)
            }
            if (partIndex == 0) meters[measureIndex] = meter
        }
    }

    val choices = tracks.entries.groupBy { it.key.part }.flatMap { (partIndex, voices) ->
        val title = partNames[parts[partIndex].getAttribute("id")].orEmpty().ifBlank { "Part ${partIndex + 1}" }
        voices.flatMap { (id, notes) ->
            val written = staves[id].orEmpty()
            val transposes = notes.values.any { bar -> bar.any { it.transpose != 0 && it.midi != null } }
            if (partStaffCounts[partIndex] <= 1) {
                val label = if (voices.size == 1) title else "$title · Voice ${id.voice}"
                listOf(PracticeVoiceChoice(id, label, transposes))
            } else written.sorted().map { staff ->
                val sharesStaff = voices.count { (other, _) -> staff in staves[other].orEmpty() } > 1
                val voiceLabel = if (sharesStaff) " · Voice ${id.voice}" else ""
                val choice = if (written.size > 1) id.copy(staff = staff) else id
                PracticeVoiceChoice(choice, "$title · Staff $staff$voiceLabel", transposes)
            }
        }
    }
    val declaredLayout = root.child("identification")?.child("miscellaneous")?.childElements("miscellaneous-field")
        ?.firstOrNull { it.getAttribute("name") == StaffLayout.FIELD }?.textContent?.trim()
    val groupedParts = root.child("part-list")?.childElements("part-group").orEmpty().any {
        it.getAttribute("type") == "start" && it.childText("group-symbol") in setOf("bracket", "line", "square")
    }
    val ensemble = parts.size > 1 && (declaredLayout == StaffLayoutKind.ENSEMBLE.wire || declaredLayout == null && groupedParts)
    val times = meters.mapIndexed { i, (beats, type) ->
        MeasureTime(beats, type, lengths[i].takeIf { it > 0 } ?: beats.toDouble() / type)
    }
    return PracticeScore(times, choices, tracks.mapValues { (_, measures) ->
        measures.mapValues { (_, notes) -> notes.sortedBy { it.onset } }
    }, staves.mapValues { (_, numbers) -> numbers.toSet() }, partStaffCounts.toList(), ensemble,
        declaredLayout == StaffLayoutKind.ALTERNATIVES.wire, readPartInstruments(root))
}

internal fun Element.wholes(divisions: Double): Double =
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
