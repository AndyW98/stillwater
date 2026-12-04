package app.stillwater.score

import kotlin.math.floor
import kotlin.math.roundToInt

/** A bar's metre for the metronome (#87): [beats] clicks of a 1/[beatType] note each, beat 1 accented. */
data class Meter(val beats: Int, val beatType: Int) {
    init { require(beats >= 1 && beatType >= 1) { "A metre has at least one beat of a positive note value" } }

    /** One beat in whole notes. */
    val beatWholes: Double get() = 1.0 / beatType

    /** Audio frames from one click to the next at [tempo] quarter notes per minute. */
    fun framesPerBeat(tempo: Int): Double = beatWholes * 4 * 60.0 * ScoreSynth.SAMPLE_RATE / tempo.coerceAtLeast(1)

    override fun toString() = "$beats/$beatType"

    companion object {
        /** The metre without a time signature. */
        val COMMON = Meter(4, 4)
    }
}

/**
 * Where a run's music comes in on a running metronome (#87): on beat [beat] (0 is the downbeat) of a bar in [meter],
 * [offsetWholes] after that beat (a start between beats). With [leadBars] the beat is at least that many bars away
 * (the count-in, heard on the metronome itself).
 */
data class BeatEntry(val beat: Int, val meter: Meter, val offsetWholes: Double = 0.0, val leadBars: Int = 0)

/**
 * The beat arithmetic shared by the metronome and playback (#87): which metre a measure has, where a measure starts
 * inside its written bar (a pickup), and on which beat a chosen place in the music comes in.
 *
 * Beat alignment, defined:
 * - A beat is a 1/beat-type note of the measure's time signature (so 6/8 has six beats), as the plan's clicks are.
 * - A start at a measure's beginning waits for the metronome's next downbeat, in that measure's metre.
 * - A start at a note waits for the next metronome beat with the same number in the bar as the beat the note is on;
 *   a note between beats comes in that far after the beat.
 * - A short first measure is a **pickup**: it ends its bar, so a one-beat pickup in 4/4 comes in on beat 4.
 *   A short measure that completes the short measure before it (a bar split across a repeat sign or a line) carries
 *   on from where that one stopped. Any other short measure starts on a downbeat.
 * - Without a usable time signature the metre is 4/4.
 */
object BeatMath {
    private const val EPS = 1e-6

    /** The metre of [measure]'s time signature, or 4/4 when there is none or it can't be counted. */
    fun meterOf(times: List<MeasureTime>, measure: Int): Meter {
        val t = times.getOrNull(measure) ?: times.lastOrNull() ?: return Meter.COMMON
        return if (t.beats in 1..64 && t.beatType in 1..128) Meter(t.beats, t.beatType) else Meter.COMMON
    }

    /**
     * Where each measure starts inside its written bar, in whole notes: 0 except for a pickup (it ends its bar) or a
     * short measure that completes the short one before it.
     */
    fun barOffsets(times: List<MeasureTime>): DoubleArray {
        val result = DoubleArray(times.size)
        for ((m, t) in times.withIndex()) {
            val meter = meterOf(times, m)
            val full = meter.beats * meter.beatWholes
            if (t.wholes >= full - EPS) continue
            if (m == 0) { result[m] = full - t.wholes; continue }
            val before = times[m - 1]
            if (meterOf(times, m - 1) != meter || before.wholes >= full - EPS) continue
            // A pickup fills its bar; only a measure that stopped short of its bar's end leaves a part over.
            val end = result[m - 1] + before.wholes
            if (end < full - EPS && end + t.wholes <= full + EPS) result[m] = end
        }
        return result
    }

    fun barOffset(times: List<MeasureTime>, measure: Int): Double = barOffsets(times).getOrElse(measure) { 0.0 }

    /** How music starting [onset] whole notes into [measure] comes in on the metronome; see the rules above. */
    fun entry(times: List<MeasureTime>, measure: Int, onset: Double, leadBars: Int = 0): BeatEntry {
        val meter = meterOf(times, measure)
        val pos = barOffset(times, measure) + onset.coerceAtLeast(0.0)
        val k = floor(pos / meter.beatWholes + EPS).toInt()
        val offset = (pos - k * meter.beatWholes).coerceAtLeast(0.0).let { if (it < EPS) 0.0 else it }
        return BeatEntry(k % meter.beats, meter, offset, leadBars)
    }
}

/**
 * Typing a tempo (#87): the metronome and playback share one tempo, in quarter notes per minute, from [MIN] to [MAX].
 * A typed value is accepted, corrected into range (with a note saying so) or rejected (the tempo stays as it was).
 */
object TempoInput {
    const val MIN = 40
    const val MAX = 208
    /** What − and + change it by. */
    const val STEP = 4

    sealed interface Result {
        /** The tempo to use: the new one, or the old one when rejected. */
        val bpm: Int
        /** What to tell the person; null when the value was taken as typed. */
        val note: String?
    }
    data class Accepted(override val bpm: Int) : Result { override val note: String? get() = null }
    data class Corrected(override val bpm: Int, override val note: String) : Result
    data class Rejected(override val bpm: Int, override val note: String) : Result

    fun clamp(bpm: Int) = bpm.coerceIn(MIN, MAX)

    /** One step slower ([by] < 0) or faster from [current], kept in range. */
    fun step(current: Int, by: Int) = clamp(current + by * STEP)

    /** Reads [text] typed over [current]. Spaces and a trailing "bpm" are ignored; decimals are rounded. */
    fun parse(text: String, current: Int): Result {
        val cleaned = text.trim().removeSuffix("bpm").removeSuffix("BPM").trim().replace(',', '.')
        if (cleaned.isEmpty()) return Rejected(current, "Type a tempo from $MIN to $MAX; it stays at $current.")
        val value = cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: return Rejected(current, "“${text.trim().take(12)}” isn't a tempo; it stays at $current.")
        val rounded = if (value > Int.MAX_VALUE) Int.MAX_VALUE else if (value < Int.MIN_VALUE) Int.MIN_VALUE else value.roundToInt()
        return when {
            rounded < MIN -> Corrected(MIN, "The slowest tempo is $MIN; set to $MIN.")
            rounded > MAX -> Corrected(MAX, "The fastest tempo is $MAX; set to $MAX.")
            rounded.toDouble() != value -> Corrected(rounded, "Tempos are whole numbers; set to $rounded.")
            else -> Accepted(rounded)
        }
    }
}
