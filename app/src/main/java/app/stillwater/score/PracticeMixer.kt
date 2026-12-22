package app.stillwater.score

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToLong
import kotlin.math.sin

/** A beat on the shared timeline (#87): at master [frame], number [index] in its bar (0 = the downbeat), in [meter]. */
data class Beat(val frame: Double, val index: Int, val meter: Meter)

/**
 * The metronome's own beats (#87): a grid of beats in audio frames on the shared timeline. Pure and deterministic, so
 * the next beat with a given number can be worked out ahead. A new [tempo] applies from the beat after the next one
 * (the next is already due), so a change is heard at the next beat; a new [nextMeter] applies at the next downbeat.
 * Beat times are kept as fractional frames, so the grid doesn't drift.
 */
class BeatGrid(var tempo: Int, meter: Meter, start: Double = 0.0) {
    var next: Beat = Beat(start, 0, meter)
        private set
    var nextMeter: Meter = meter

    private fun after(b: Beat): Beat {
        val i = b.index + 1
        val wrap = i >= b.meter.beats
        return Beat(b.frame + b.meter.framesPerBeat(tempo), if (wrap) 0 else i, if (wrap) nextMeter else b.meter)
    }

    /** Returns the next beat and moves on to the one after it. */
    fun advance(): Beat = next.also { next = after(it) }

    /** Starts again with a downbeat at [at]. */
    fun restart(at: Double, meter: Meter = nextMeter) { nextMeter = meter; next = Beat(at, 0, meter) }

    /** Carries on from [beat] (one a run played), skipping beats before [notBefore]. */
    fun continueAfter(beat: Beat, notBefore: Double) {
        next = after(Beat(beat.frame, beat.index.coerceAtMost(beat.meter.beats - 1), beat.meter))
        while (next.frame < notBefore) advance()
    }

    /** The first coming beat at or after [from] numbered [index] in a bar of [meter]; null if none within 4 bars. */
    fun find(index: Int, meter: Meter, from: Double): Beat? {
        val target = index.coerceIn(0, meter.beats - 1)
        var b = next
        val limit = 4 * (maxOf(meter.beats, b.meter.beats, nextMeter.beats) + 1) + 64
        repeat(limit + 1) {
            if (b.frame >= from - 1e-6 && b.index == target && b.meter == meter) return b
            b = after(b)
        }
        return null
    }
}

/** A click in a run, at run [frame], numbered [index] in a bar of [meter]; [cue] for count-in and lead-in bars. */
data class RunClick(val frame: Int, val index: Int, val meter: Meter, val cue: Boolean)

/** The notes of a run, mono at [ScoreSynth.SAMPLE_RATE] and without clicks: rendered ahead ([PcmAudio]) or as they play. */
interface RunAudio {
    /** How long it is, in frames. */
    val frames: Int

    /**
     * Adds frames [from] until [from] + [count] to [mix] at [at]; they are all inside the run. Called on the audio
     * thread, in order except after a loop, a pause or a seek.
     */
    fun mixInto(from: Int, mix: FloatArray, at: Int, count: Int)
}

class PcmAudio(private val pcm: ShortArray) : RunAudio {
    override val frames get() = pcm.size
    override fun mixInto(from: Int, mix: FloatArray, at: Int, count: Int) {
        for (i in 0 until count) mix[at + i] += pcm[from + i] / 32768f
    }
}

/** One run's audio for a [BeatSync] mixer: the notes alone, the clicks kept apart, and how it lines up. */
class PcmRun(
    val audio: RunAudio,
    /** Where the audio goes back to at its end, or -1 to play once. */
    val loopFromFrame: Int = -1,
    val clicks: List<RunClick> = emptyList(),
    /** Come in on this beat of the running metronome; null (or the metronome off) starts at once. */
    val entry: BeatEntry? = null,
    /** Take over from the run playing now at this audio time of *that* run (a beat): a live re-plan. */
    val switchAtMs: Long? = null,
    /** The run [switchAtMs] counts in. If another one has taken over meanwhile, this run starts at once instead. */
    val switchFrom: PcmRun? = null,
)

/** A [PcmPlayer] that shares its clock with a metronome (#87): playback is mixed into the metronome's stream. */
interface BeatSync {
    /** Starts [run]; [onDone] when a run that plays once has played out. */
    fun startRun(run: PcmRun, onDone: () -> Unit)
    /** Whether the metronome is sounding. */
    val metronomeOn: Boolean
    /** The current run's audio time (ms) of its first click still at least [leadMs] from being mixed; null if none. */
    fun nextRunBeatMs(leadMs: Long): Long?
    /** True while a started run waits for its beat. */
    fun waiting(): Boolean
}

/**
 * The practice audio's one clock (#87): a metronome and the score's playback mixed into one stream of frames, pulled
 * by the audio output ([render]). The metronome is the master timeline: every click and note is placed at a frame
 * on it, so playback can come in exactly on a beat and the two never drift apart.
 *
 * - With no run sounding the metronome's [BeatGrid] clicks (when it is on).
 * - A run's clicks are on the same beats (it was placed on the grid, at the grid's tempo): while it sounds, its own
 *   clicks replace the grid's, so the metronome follows the music's bars (metre changes, pickups, skipped rests);
 *   they sound only with the metronome on, except count-in and lead-in clicks ([RunClick.cue]), which always do.
 * - When a run stops or pauses, the grid carries on from the run's last beat, so the click never jumps.
 * - [startRun] with an entry waits for the matching beat; [resume] with the metronome on waits for the beat the
 *   music paused in and repeats from it; a switch ([PcmRun.switchAtMs]) hands over at a beat, without a gap.
 *
 * Pure logic: JVM tests pump [render] and read the frames. All methods are thread-safe; callbacks run through [post].
 */
class PracticeMixer(
    /** Runs a run's done callback (the real app posts to the main thread). */
    private val post: (() -> Unit) -> Unit = { it() },
) : PcmPlayer, BeatSync {
    private val lock = Any()

    /** Frames mixed so far: the master timeline. Anything placed at or after it is mixed on time. */
    @Volatile var rendered = 0L
        private set

    /** Frames the listener has heard (behind [rendered] by the output's buffer); the output sets it. */
    var played: () -> Long = { rendered }

    /** Called (outside the lock) when there is something to sound, so the output can start pulling. */
    var onActive: () -> Unit = {}

    private var on = false
    private var accent = true
    private val grid = BeatGrid(100, Meter.COMMON)

    private class Layer(val run: PcmRun, val onDone: () -> Unit, var start: Long, var from: Long) {
        val size = run.audio.frames
        val loopFrom = run.loopFromFrame.takeIf { it in 0 until size } ?: -1
        val len = if (loopFrom >= 0) size - loopFrom else 0
        val loopClicks = if (loopFrom >= 0) run.clicks.filter { it.frame >= loopFrom } else emptyList()
        var pausedAt = -1L
        var pass = 0
        var i = 0
        /** The last click reached, in run frames (unwrapped) and master frames. */
        var lastRun: Pair<Long, RunClick>? = null
        var last: Beat? = null
        val paused get() = pausedAt >= 0

        fun pcmIndex(j: Long): Int = if (j < size || loopFrom < 0) j.toInt() else (loopFrom + (j - loopFrom) % len).toInt()
        fun ended(j: Long) = loopFrom < 0 && j >= size

        fun click(): Pair<Long, RunClick>? = when {
            pass == 0 -> run.clicks.getOrNull(i)?.let { it.frame.toLong() to it }
            else -> loopClicks.getOrNull(i)?.let { it.frame.toLong() + pass.toLong() * len to it }
        }

        fun nextClick() {
            i++
            val list = if (pass == 0) run.clicks else loopClicks
            if (i >= list.size && loopFrom >= 0 && loopClicks.isNotEmpty()) { pass++; i = 0 }
        }

        /** Positions the click iterator at the first click at or after run frame [j]. */
        fun seek(j: Long) {
            if (j < size || loopFrom < 0) {
                pass = 0
                i = run.clicks.indexOfFirst { it.frame >= j }.let { if (it < 0) run.clicks.size else it }
                if (i >= run.clicks.size && loopFrom >= 0 && loopClicks.isNotEmpty()) { pass = 1; i = 0 }
            } else {
                pass = (1 + (j - size) / len).toInt()
                i = loopClicks.indexOfFirst { it.frame + pass.toLong() * len >= j }.let { if (it < 0) loopClicks.size else it }
                if (i >= loopClicks.size) { pass++; i = 0 }
            }
        }
    }

    private var layer: Layer? = null
    private var queued: Layer? = null

    private class Voice(val start: Long, val wave: FloatArray)
    private val voices = ArrayList<Voice>()
    private val recent = ArrayDeque<Beat>()

    // --- The metronome ---

    val metronomeRunning: Boolean get() = synchronized(lock) { on }
    override val metronomeOn: Boolean get() = metronomeRunning

    /** Switches the clicks on or off. Never touches playback. On starts with a downbeat at once (unless a run plays). */
    fun setMetronome(running: Boolean) {
        synchronized(lock) {
            if (running == on) return
            on = running
            if (running && !sounding(rendered)) grid.restart(rendered.toDouble())
        }
        if (running) onActive()
    }

    /** The shared tempo (quarter notes per minute); the click changes at the next beat. */
    fun setTempo(bpm: Int) { synchronized(lock) { grid.tempo = TempoInput.clamp(bpm) } }

    /** The metre the metronome clicks in from its next downbeat. */
    fun setMeter(meter: Meter) { synchronized(lock) { grid.nextMeter = meter } }

    fun setAccent(accented: Boolean) { synchronized(lock) { accent = accented } }

    /** The beat the listener is hearing now, while the metronome is on. */
    fun currentBeat(): Beat? = synchronized(lock) {
        if (!on) null else played().toDouble().let { now -> recent.lastOrNull { it.frame <= now } }
    }

    /** Nothing to sound: the output may stop pulling. */
    fun idle(): Boolean = synchronized(lock) { !on && layer?.paused != false && queued == null && voices.isEmpty() }

    // --- Playback (PcmPlayer and BeatSync) ---

    override fun start(pcm: ShortArray, onDone: () -> Unit) = startRun(PcmRun(PcmAudio(pcm)), onDone)
    override fun start(pcm: ShortArray, loopFromFrame: Int, onDone: () -> Unit) = startRun(PcmRun(PcmAudio(pcm), loopFromFrame), onDone)
    override val sync: BeatSync get() = this

    override fun startRun(run: PcmRun, onDone: () -> Unit) {
        synchronized(lock) {
            val current = layer
            val switchAt = run.switchAtMs
            if (switchAt != null && current != null && !current.paused && (run.switchFrom ?: current.run) === current.run) {
                val at = current.start + ScoreSynth.frameOf(switchAt)
                val next = Layer(run, onDone, at, maxOf(at, rendered)).also { it.seek(it.from - it.start) }
                if (at <= rendered) { next.last = current.last; layer = next; queued = null } else queued = next
            } else {
                drop()
                val entry = run.entry
                val beat = if (entry != null && on) {
                    grid.nextMeter = entry.meter
                    val lead = entry.leadBars * entry.meter.beats * entry.meter.framesPerBeat(grid.tempo)
                    grid.find(entry.beat, entry.meter, rendered + lead)
                } else null
                val start = if (beat == null || entry == null) rendered
                else (beat.frame + entry.offsetWholes * 4 * 60.0 * ScoreSynth.SAMPLE_RATE / grid.tempo).roundToLong()
                layer = Layer(run, onDone, start, start).also { it.seek(0) }
            }
        }
        onActive()
    }

    /** Ends the run now: the grid carries on from its last beat. */
    private fun drop() {
        layer?.let { l -> if (!l.paused) l.last?.let { grid.continueAfter(it, rendered.toDouble()) } }
        layer = null
        queued = null
    }

    override fun pause() {
        synchronized(lock) {
            queued?.let { q -> q.last = layer?.last; layer = q; queued = null }
            val l = layer ?: return
            if (l.paused) return
            l.pausedAt = maxOf(rendered, l.from) - l.start
            l.last?.let { grid.continueAfter(it, rendered.toDouble()) }
        }
    }

    override fun resume() {
        synchronized(lock) {
            val l = layer ?: return
            if (!l.paused) return
            val at = l.pausedAt
            l.pausedAt = -1
            val sounded = l.lastRun
            val entry = l.run.entry
            if (on && sounded != null && rendered > l.from) {
                // Back to the beat the music paused in, coming in on that beat of the running metronome.
                val (j, c) = sounded
                val beat = grid.find(c.index, c.meter, rendered.toDouble())
                if (beat != null) {
                    l.from = beat.frame.roundToLong(); l.start = l.from - j; l.seek(j)
                    return@synchronized
                }
            } else if (on && entry != null && at == l.from - l.start) {
                val beat = grid.find(entry.beat, entry.meter, rendered.toDouble())
                if (beat != null) {
                    l.start = (beat.frame + entry.offsetWholes * 4 * 60.0 * ScoreSynth.SAMPLE_RATE / grid.tempo).roundToLong() - at
                    l.from = l.start + at; l.seek(at)
                    return@synchronized
                }
            }
            l.start = rendered - at; l.from = rendered; l.seek(at)
        }
        onActive()
    }

    override fun stop() { synchronized(lock) { drop() } }

    /** The run's audio time: negative before a switch takes over (the old run is still playing) and while waiting. */
    override fun positionMs(): Long {
        synchronized(lock) {
            queued?.let { return ms(played() - it.start) }
            val l = layer ?: return 0
            if (l.paused) return ms(l.pausedAt)
            return ms(maxOf(played(), l.from) - l.start)
        }
    }

    private fun ms(frames: Long): Long = Math.floorDiv(frames * 1000, ScoreSynth.SAMPLE_RATE.toLong())

    override fun waiting(): Boolean = synchronized(lock) {
        val l = layer
        l != null && queued == null && !l.paused && played() < l.from
    }

    override fun nextRunBeatMs(leadMs: Long): Long? {
        synchronized(lock) {
            val l = layer?.takeIf { !it.paused && queued == null } ?: return null
            val from = maxOf(rendered + ScoreSynth.frameOf(leadMs), l.from) - l.start
            val probe = Layer(l.run, {}, 0, 0).also { it.seek(from) }
            val (j, _) = probe.click() ?: return null
            if (l.ended(j)) return null
            return (j * 1000.0 / ScoreSynth.SAMPLE_RATE).roundToLong()
        }
    }

    private fun sounding(f: Long): Boolean {
        val l = layer ?: return false
        return !l.paused && f >= l.from && !l.ended(f - l.start)
    }

    // --- Mixing ---

    /** Mixes the next [out].size frames. Called by the audio output; callbacks go through [post] afterwards. */
    fun render(out: ShortArray) {
        val mix = FloatArray(out.size)
        val done = ArrayList<() -> Unit>()
        synchronized(lock) {
            val a = rendered
            val end = a + out.size
            var f = a
            while (f < end) {
                queued?.takeIf { it.start <= f }?.let { q -> q.last = layer?.last; layer = q; queued = null }
                val q = queued
                val stop = if (q != null && q.start < end) q.start else end
                span(a, f, stop, mix)
                f = stop
            }
            for (v in voices) {
                val from = maxOf(v.start, a)
                val to = minOf(v.start + v.wave.size, end)
                for (x in from until to) mix[(x - a).toInt()] += v.wave[(x - v.start).toInt()]
            }
            voices.removeAll { it.start + it.wave.size <= end }
            rendered = end
            val l = layer
            if (l != null && !l.paused && l.ended(end - l.start)) {
                l.last?.let { grid.continueAfter(it, end.toDouble()) }
                layer = null
                done += l.onDone
            }
        }
        for (i in out.indices) out[i] = (mix[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        done.forEach { post(it) }
    }

    private fun span(a: Long, f0: Long, f1: Long, mix: FloatArray) {
        val l = layer
        if (l != null && !l.paused) {
            var f = maxOf(f0, l.from)
            while (f < f1) {
                val j = f - l.start
                if (l.ended(j)) break
                val from = l.pcmIndex(j)
                val count = minOf(f1 - f, (l.size - from).toLong()).toInt() // up to the end of the run or of this lap
                l.run.audio.mixInto(from, mix, (f - a).toInt(), count)
                f += count
            }
            while (true) {
                val (j, c) = l.click() ?: break
                val at = l.start + j
                if (at >= f1) break
                l.nextClick()
                if (at < l.from) continue
                val beat = Beat(at.toDouble(), c.index, c.meter)
                l.lastRun = j to c
                l.last = beat
                beat(beat, audible = c.cue || on, accented = c.index == 0 && (c.cue || accent))
            }
        }
        while (grid.next.frame < f1) {
            val b = grid.advance()
            if (!sounding(b.frame.toLong())) beat(b, audible = on, accented = b.index == 0 && accent)
        }
    }

    private fun beat(b: Beat, audible: Boolean, accented: Boolean) {
        if (!audible) return
        recent.addLast(b)
        while (recent.size > 16) recent.removeFirst()
        voices += Voice(b.frame.roundToLong(), if (accented) ACCENT else PLAIN)
    }

    companion object {
        private fun wave(hz: Double) = FloatArray((ScoreSynth.SAMPLE_RATE * 0.03).toInt()) { i ->
            (sin(2 * PI * hz * i / ScoreSynth.SAMPLE_RATE) * exp(-i / (ScoreSynth.SAMPLE_RATE * 0.006)) * 0.5).toFloat()
        }
        /** The same clicks as [ScoreSynth]: 1600 Hz on beat 1, 1000 Hz on the others. */
        private val ACCENT = wave(1600.0)
        private val PLAIN = wave(1000.0)
    }
}
