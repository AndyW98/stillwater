package app.stillwater.synth

import app.stillwater.score.BeatEntry
import app.stillwater.score.PcmRun
import app.stillwater.score.RunAudio
import app.stillwater.score.RunClick
import app.stillwater.score.ScoreSynth
import kotlin.math.abs
import kotlin.math.roundToLong

/** The part of a piece to repeat, in its own tempo; [end] is not included. */
data class PlayRange(val start: Long, val end: Long) {
    init { require(start in 0 until end) { "A loop starts before it ends" } }
}

/**
 * Drives one [Synth] through a [Performance]. Runs of the same piece share it, so that a run taking over where the
 * last one is (a change of speed) lets the sounding notes ring on instead of striking them again.
 */
internal class Sequencer(val performance: Performance, private val synth: Synth) {
    private var next = 0
    /** Where it has played to, or -1 before the first note. */
    private var cursor = -1.0
    private var scratch = FloatArray(1024)
    private val held = IntArray(16 * 128)
    private val velocities = IntArray(16 * 128)

    /** Gets ready to play from [micros] unless it is already there. */
    fun moveTo(micros: Double) {
        if (cursor >= 0 && abs(cursor - micros) <= SAME_PLACE_MICROS) return
        synth.quenchAll()
        synth.resetChannels()
        // Instruments, controllers and pedals as they are here, and the notes that are still held.
        held.fill(0)
        next = performance.indexAt(micros.roundToLong())
        synth.chasing = true
        for (i in 0 until next) {
            if (!performance.isNote(i)) { performance.send(i, synth); continue }
            val slot = performance.channel(i) * 128 + performance.key(i)
            if (performance.isNoteOn(i)) { held[slot]++; velocities[slot] = performance.value(i) } else if (held[slot] > 0) held[slot]--
        }
        synth.chasing = false
        for (slot in held.indices) if (slot / 128 != Synth.PERCUSSION) {
            repeat(held[slot]) { synth.noteOn(slot / 128, slot % 128, velocities[slot]) }
        }
        cursor = micros
    }

    /** Adds [count] frames to [mix], starting [offset] frames after [base] at [framesPerMicro]. */
    fun play(base: Long, offset: Int, framesPerMicro: Double, mix: FloatArray, at: Int, count: Int) {
        if (scratch.size < count) scratch = FloatArray(count)
        var f = 0
        while (f < count) {
            while (next < performance.size && frame(next, base, framesPerMicro) <= offset + f) performance.send(next++, synth)
            val until = if (next < performance.size) (frame(next, base, framesPerMicro) - offset).coerceAtMost(count.toLong()).toInt() else count
            synth.render(scratch, f, until - f)
            f = until
        }
        for (i in 0 until count) mix[at + i] += scratch[i]
        cursor = base + (offset + count) / framesPerMicro
    }

    private fun frame(i: Int, base: Long, framesPerMicro: Double) = ((performance.micros(i) - base) * framesPerMicro).roundToLong()

    private companion object {
        /** A run is placed to the millisecond, so the place it continues from can be this far off. */
        const val SAME_PLACE_MICROS = 4_000.0
    }
}

/**
 * One run of a piece from [from] at [speed], for the shared [app.stillwater.score.PracticeMixer]: synthesized as it
 * plays, so a long piece starts at once and takes no memory. With a [loop] it plays on to the loop's end and then
 * the loop again and again; a start outside the loop's end begins at the loop.
 */
internal class PerformanceAudio(
    private val sequencer: Sequencer, from: Long, speed: Double, private val loop: PlayRange? = null,
) : RunAudio {
    private val piece get() = sequencer.performance
    private val framesPerMicro = ScoreSynth.SAMPLE_RATE / 1_000_000.0 / speed
    private val end = loop?.end?.coerceAtMost(piece.durationMicros) ?: piece.durationMicros
    private val start = from.coerceAtLeast(0).let { if (loop != null && it >= end) loop.start else it.coerceAtMost(end) }

    /** The first pass is frames 0 until [lapAt]; one whole lap of the loop follows it. */
    private val lapAt = if (loop == null || start == loop.start) 0 else frames(end - start)
    private val lapBase = if (loop == null) start else loop.start

    val loopFromFrame: Int get() = if (loop == null) -1 else lapAt

    override val frames: Int = lapAt + frames(end - lapBase) + if (loop == null) TAIL_FRAMES else 0

    private fun frames(micros: Long): Int = (micros * framesPerMicro).roundToLong().coerceIn(1, MAX_FRAMES).toInt()

    override fun mixInto(from: Int, mix: FloatArray, at: Int, count: Int) {
        var f = from
        val stop = from + count
        while (f < stop) {
            val lap = f >= lapAt
            val base = if (lap) lapBase else start
            val offset = if (lap) f - lapAt else f
            val n = (if (lap) stop else minOf(stop, lapAt)) - f
            sequencer.moveTo(base + offset / framesPerMicro)
            sequencer.play(base, offset, framesPerMicro, mix, at + f - from, n)
            f += n
        }
    }

    /** Where in the piece audio time [ms] of this run is. */
    fun microsAt(ms: Long): Long {
        var f = ms.coerceAtLeast(0) * ScoreSynth.SAMPLE_RATE / 1000
        if (loop != null && f >= frames) f = lapAt + (f - lapAt) % (frames - lapAt)
        val micros = if (f < lapAt) start + f / framesPerMicro else lapBase + (f - lapAt) / framesPerMicro
        return micros.toLong().coerceAtMost(end)
    }

    /** Where playing on without the loop continues from audio time [ms]: a lap ending just then doesn't start again. */
    fun microsLeavingAt(ms: Long): Long {
        val f = ms * ScoreSynth.SAMPLE_RATE / 1000
        val lapEnds = loop != null && f >= frames && (f - lapAt) % (frames - lapAt) < ScoreSynth.SAMPLE_RATE / 500
        return if (lapEnds) end else microsAt(ms)
    }

    /** The piece's beats as this run's clicks, so the metronome follows its tempo and metre changes. */
    fun clicks(): List<RunClick> {
        fun section(from: Long, at: Int) = piece.beats.filter { it.micros in from until end }
            .map { RunClick(at + ((it.micros - from) * framesPerMicro).roundToLong().toInt(), it.index, it.meter, cue = false) }
        return (if (lapAt > 0) section(start, 0) else emptyList()) + section(lapBase, lapAt)
    }

    fun run(entry: BeatEntry?, switchAtMs: Long? = null, switchFrom: PcmRun? = null) =
        PcmRun(this, loopFromFrame, clicks(), entry, switchAtMs, switchFrom)

    private companion object {
        /** Time for the last notes to die away: two seconds. */
        const val TAIL_FRAMES = 2 * ScoreSynth.SAMPLE_RATE
        /** Leaves room for a first pass, a lap and the tail in an Int: over four hours each. */
        const val MAX_FRAMES = 700_000_000L
    }
}
