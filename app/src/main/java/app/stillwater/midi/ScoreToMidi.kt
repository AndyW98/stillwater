package app.stillwater.midi

import app.stillwater.score.MeasureTime
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PlayOrder
import app.stillwater.score.ScoreTransposition
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A written measure as it is played: once for each time it comes round. [wholes] is its length in whole notes. */
data class PlayedBar(val measure: Int, val startTick: Long, val wholes: Double)

/** A score turned into MIDI, the measures it plays in order, and what a listener should know about it. */
data class ScoreMidi(val file: MidiFile, val bars: List<PlayedBar>, val warnings: List<String>) {
    val measures: Int get() = bars.size
}

/** The score can't become MIDI; the message says why, for the person. */
class ScoreToMidiException(message: String) : Exception(message)

/**
 * Turns a MusicXML score into a format 1 MIDI file (#97), on the device: a first track with the tempo and metre, then
 * one track per part. It sounds as Stillwater plays the score: at concert pitch with the listener's transposition,
 * repeats and jumps written out in played order ([PlayOrder]), ties joined. Unlike practice playback it follows the
 * written tempo changes and dynamics. Whatever MIDI can't carry is named in [ScoreMidi.warnings], never dropped silently.
 */
object ScoreToMidi {
    const val TICKS_PER_QUARTER = 480

    /** Used when the score has no tempo, as in practice playback. */
    private const val DEFAULT_TEMPO = 100.0

    /** Far beyond real music: a damaged file must not fill the phone's memory. */
    private const val MAX_MEASURES = 20_000
    private const val MAX_NOTES = 300_000

    /** Every channel but General MIDI's percussion one. */
    private val MELODIC = (0..15).filter { it != MIDI_PERCUSSION_CHANNEL }

    private class Sounding(val channel: Int, val key: Int, val start: Long, var end: Long, var velocity: Int)

    fun convert(score: MusicXmlScore, transposition: ScoreTransposition = ScoreTransposition()): ScoreMidi {
        val practice = score.practiceScore()
        val marks = score.soundMarks()
        val order = PlayOrder.of(score)
        if (order.size > MAX_MEASURES) throw ScoreToMidiException("This score is too long to export once its repeats are played.")
        val warnings = ArrayList<String>()

        // Where each played bar starts.
        val starts = LongArray(order.size + 1)
        order.forEachIndexed { k, m -> starts[k + 1] = starts[k] + ticks(practice.times[m].wholes) }

        val conductor = ArrayList<MidiEvent>()
        var meter: Pair<Int, Int>? = null
        var tempo: Double? = null
        order.forEachIndexed { k, m ->
            meterOf(practice.times[m])?.takeIf { it != meter }?.let {
                meter = it
                conductor += MidiEvent.TimeSignature(starts[k], it.first, it.second)
            }
            fun tempo(tick: Long, bpm: Double) {
                if (bpm == tempo) return
                tempo = bpm
                conductor += MidiEvent.Tempo(tick, (60_000_000 / bpm).roundToInt())
            }
            // After a jump the bar has the tempo it was written with, whatever was playing before.
            tempo(starts[k], marks.tempoAt(m) ?: DEFAULT_TEMPO)
            marks.tempos[m].filter { it.onset > 1e-9 }.forEach { tempo(starts[k] + ticks(it.onset), it.value) }
        }
        conductor.sortBy { it.tick }
        if (marks.tempos.all { it.isEmpty() }) {
            warnings += "No tempo is written in the score, so the MIDI plays at ${DEFAULT_TEMPO.toInt()} beats per minute."
        }

        val voices = practice.voicesForMix(practice.focusVoices())
        if (practice.alternatives && practice.tracks.size > voices.size) {
            warnings += "The score has alternative lines. Only the top one is in the MIDI."
        }
        val tracks = ArrayList<MidiTrack>()
        val noSound = ArrayList<String>()
        var melodicParts = 0
        var notes = 0
        val unnamed = HashSet<Any>()
        val outOfRange = HashSet<Any>()
        for ((part, partVoices) in voices.groupBy { it.part }.toSortedMap()) {
            val instrument = practice.instruments[part]
            val channel = if (instrument.percussion) MIDI_PERCUSSION_CHANNEL else MELODIC[melodicParts % MELODIC.size]
            val sounding = ArrayList<Sounding>()
            for (voice in partVoices) {
                val track = practice.track(voice)
                val ties = HashMap<Int, Sounding>()
                var previous = -2
                order.forEachIndexed { k, m ->
                    if (previous + 1 != m) ties.clear()
                    previous = m
                    track[m].orEmpty().forEachIndexed { i, note ->
                        val key = when {
                            note.unpitched -> note.percussionKey ?: run { unnamed += Triple(voice, m, i); return@forEachIndexed }
                            note.midi == null -> return@forEachIndexed
                            else -> note.midi + transposition.sounding(part, note.transpose, instrument.percussion)
                        }
                        if (key !in 0..127) { outOfRange += Triple(voice, m, i); return@forEachIndexed }
                        val start = starts[k] + ticks(note.onset)
                        val end = maxOf(start + 1, starts[k] + ticks(note.onset + note.wholes))
                        val tied = ties.remove(key)?.takeIf { note.tieStop && abs(it.end - start) <= 1 }
                        val now = if (tied != null) tied.also { it.end = end } else {
                            if (++notes > MAX_NOTES) throw ScoreToMidiException("This score has too many notes to export.")
                            Sounding(
                                if (note.unpitched) MIDI_PERCUSSION_CHANNEL else channel, key, start, end,
                                marks.velocityAt(part, m, note.onset),
                            ).also { sounding += it }
                        }
                        if (note.tieStart) ties[key] = now
                    }
                }
            }
            if (sounding.isEmpty()) continue
            val events = ArrayList<MidiEvent>()
            events += MidiEvent.Text(0, MidiEvent.Text.TRACK_NAME, instrument.displayName)
            if (!instrument.percussion) {
                melodicParts++
                val program = transposition.program(part, instrument.midiProgram)?.takeIf { it in 1..128 }
                if (program != null) events += MidiEvent.ProgramChange(0, channel, program - 1) else noSound += instrument.displayName
            }
            val played = separate(sounding).flatMap { n ->
                listOf(MidiEvent.NoteOn(n.start, n.channel, n.key, n.velocity), MidiEvent.NoteOff(n.end, n.channel, n.key))
            }
            // At the same moment a note ends before the next begins, or the new one would be cut off at once.
            events += played.sortedWith(compareBy({ it.tick }, { it is MidiEvent.NoteOn }))
            tracks += MidiTrack(events, starts.last())
        }
        if (tracks.isEmpty()) {
            throw ScoreToMidiException(
                if (unnamed.isEmpty()) "There are no notes to export in this score."
                else "This score's percussion doesn't say which drums to use, so there is nothing to export.",
            )
        }

        if (noSound.isNotEmpty()) {
            val names = noSound.take(3).joinToString(", ") + if (noSound.size > 3) " and ${noSound.size - 3} more" else ""
            warnings += "No instrument sound is set for $names. Most apps will play piano."
        }
        if (melodicParts > MELODIC.size) warnings += "MIDI has room for ${MELODIC.size} instruments, so some parts share a sound."
        if (unnamed.isNotEmpty()) warnings += "${count(unnamed.size, "percussion note")} left out: the score doesn't say which drum to use."
        if (outOfRange.isNotEmpty()) warnings += "${count(outOfRange.size, "note")} left out: outside MIDI's range."
        if (marks.graceNotes > 0) warnings += "${count(marks.graceNotes, "grace note")} left out."
        if (marks.ornaments) warnings += "Trills and other ornaments play as plain notes."
        if (marks.microtones) warnings += "Quarter tones play as plain semitones."

        val file = MidiFile(
            MidiFormat.SIMULTANEOUS, MidiDivision.Ppq(TICKS_PER_QUARTER), listOf(MidiTrack(conductor, starts.last())) + tracks,
        )
        return ScoreMidi(file, order.mapIndexed { k, m -> PlayedBar(m, starts[k], practice.times[m].wholes) }, warnings)
    }

    private fun ticks(wholes: Double): Long = (wholes * 4 * TICKS_PER_QUARTER).roundToLong()

    private fun count(n: Int, what: String) = if (n == 1) "1 $what was" else "$n ${what}s were"

    /**
     * The metre that makes this bar its actual length, so a pickup or a split bar doesn't push later bar lines out of
     * place in the app that opens the file. Null when no MIDI metre fits.
     */
    private fun meterOf(time: MeasureTime): Pair<Int, Int>? {
        var type = time.beatType.takeIf { it.countOneBits() == 1 } ?: 4
        while (type <= 64) {
            val beats = time.wholes * type
            if (abs(beats - beats.roundToInt()) < 1e-6 && beats.roundToInt() in 1..255) return beats.roundToInt() to type
            type *= 2
        }
        return null
    }

    /**
     * One channel can sound a key once at a time, but two voices may write the same pitch together: notes starting
     * together become one, and a held note gives way to the new one, which then lasts as long as either.
     */
    private fun separate(notes: List<Sounding>): List<Sounding> = notes.groupBy { it.channel to it.key }.values.flatMap { same ->
        val out = ArrayList<Sounding>()
        for (note in same.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && note.start < last.end) {
                if (note.start == last.start) {
                    last.end = maxOf(last.end, note.end)
                    last.velocity = maxOf(last.velocity, note.velocity)
                    continue
                }
                note.end = maxOf(note.end, last.end)
                last.end = note.start
            }
            out += note
        }
        out
    }
}
