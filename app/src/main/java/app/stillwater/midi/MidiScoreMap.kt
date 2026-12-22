package app.stillwater.midi

import app.stillwater.score.MusicXmlScore
import app.stillwater.score.ScoreTransposition
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Where a score's MIDI is in the written music (#102), in both directions. There is only one when the MIDI is known to
 * play the score note for note ([verified]); otherwise nothing is highlighted, rather than something wrong.
 */
class MidiScoreMap private constructor(private val bars: List<PlayedBar>, private val timeline: MidiTimeline) {
    private val ticksPerWhole = 4L * ScoreToMidi.TICKS_PER_QUARTER

    /** The written measure sounding at [micros] and how many whole notes into it. Null once the music is over. */
    fun positionAt(micros: Long): Pair<Int, Double>? {
        val tick = timeline.tickAt(micros)
        if (micros < 0 || tick >= timeline.endTick) return null
        val found = bars.binarySearchBy(tick) { it.startTick }
        val bar = bars.getOrNull(if (found >= 0) found else -found - 2) ?: return null
        return bar.measure to (tick - bar.startTick) / ticksPerWhole.toDouble()
    }

    /**
     * When [measure] is played, [onset] whole notes into it. A repeated measure gives the time closest to [near]. Null
     * for a measure the MIDI never plays.
     */
    fun microsAt(measure: Int, onset: Double, near: Long = 0): Long? = bars.filter { it.measure == measure }
        .map { timeline.microsAt(it.startTick + (onset.coerceIn(0.0, it.wholes) * ticksPerWhole).roundToLong()) }
        .minByOrNull { abs(it - near) }

    companion object {
        /**
         * The map between [file] and [score], or null when [file] doesn't play exactly what [score] says: it was made
         * from another version of the score, or changed since. Playing it in another key is no difference. Slow for a
         * long score: call it off the main thread.
         */
        fun verified(file: MidiFile, score: MusicXmlScore, transposition: ScoreTransposition = ScoreTransposition()): MidiScoreMap? {
            val expected = try {
                ScoreToMidi.convert(score, transposition)
            } catch (_: ScoreToMidiException) {
                return null
            }
            if (file.format != expected.file.format || file.division != expected.file.division) return null
            if (file.warnings.isNotEmpty() || fingerprint(file) != fingerprint(expected.file)) return null
            return MidiScoreMap(expected.bars, file.timeline())
        }

        /** Every tempo, metre and note of a file, with each track's notes relative to its first. */
        private fun fingerprint(file: MidiFile): List<Any> = file.tracks.map { track ->
            val timing = track.events.filter { it is MidiEvent.Tempo || it is MidiEvent.TimeSignature }
            val notes = track.notes().sortedWith(compareBy({ it.startTick }, { it.channel }, { it.key }))
            val first = notes.firstOrNull { it.channel != MIDI_PERCUSSION_CHANNEL }?.key ?: 0
            Triple(timing, track.endTick, notes.map { n ->
                listOf(n.channel, if (n.channel == MIDI_PERCUSSION_CHANNEL) n.key else n.key - first, n.startTick, n.endTick)
            })
        }
    }
}
