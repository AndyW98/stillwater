package app.stillwater.score

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin

/** One tone to sound: [midi] note number from [startMs] for [durationMs]. */
data class ToneEvent(val startMs: Long, val durationMs: Long, val midi: Int)

/** A metronome click at [startMs]; [accent] on beat 1. */
data class ClickEvent(val startMs: Long, val accent: Boolean)

/** The note or rest at ([measure], [onset] whole notes) is current from [startMs]: drives the viewer's highlight. */
data class PlayStep(val startMs: Long, val measure: Int, val onset: Double)

/** Everything to sound for one run, timed from the start of the count-in (or of the first note without one). */
data class PlayPlan(
    val tones: List<ToneEvent>, val clicks: List<ClickEvent>, val steps: List<PlayStep>,
    val totalMs: Long, val countInMs: Long,
    /** The measure it starts from, how long a whole note lasts, and where each measure starts (whole notes). */
    val from: Int = 0, val msPerWhole: Double = 0.0, val starts: List<Double> = emptyList(),
) {
    /**
     * Where the music is [positionMs] into this run: (measure, whole notes into it), moving continuously. Null
     * during the count-in.
     */
    fun positionAt(positionMs: Long): Pair<Int, Double>? {
        if (positionMs < countInMs || starts.size < 2 || msPerWhole <= 0) return null
        val t = starts[from] + (positionMs - countInMs) / msPerWhole
        val m = (from until starts.size - 1).lastOrNull { starts[it] <= t + 1e-9 } ?: from
        return m to (t - starts[m]).coerceAtMost(starts[m + 1] - starts[m])
    }
}

/**
 * Turns part 1, voice 1 of a score into timed tones (#49). Pure: no audio here. [bpm] is quarter notes per minute.
 * Rests are silent, a tied note is merged into the next note of the same pitch, and a transposing part sounds at
 * concert pitch unless `concert` is false. Repeats and tempo changes aren't followed (v1).
 */
object ScorePlayback {
    fun events(score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0): List<ToneEvent> =
        plan(score, bpm, concert, fromMeasure, countIn = false, metronome = false).tones

    fun plan(
        score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0,
        countIn: Boolean, metronome: Boolean,
    ): PlayPlan {
        val msPerWhole = 4 * 60_000.0 / bpm.coerceAtLeast(1)
        val shift = score.settings().transposition.takeIf { concert }?.let { it.chromatic + 12 * it.octave } ?: 0
        val times = score.measureTimes()
        if (times.isEmpty()) return PlayPlan(emptyList(), emptyList(), emptyList(), 0, 0)
        val from = fromMeasure.coerceIn(0, times.lastIndex)
        val starts = DoubleArray(times.size + 1)
        times.forEachIndexed { i, t -> starts[i + 1] = starts[i] + t.wholes }
        fun ms(wholes: Double) = (wholes * msPerWhole).roundToLong()
        val base = starts[from]
        val lead = if (countIn) ms(times[from].wholes) else 0L

        val tones = ArrayList<ToneEvent>()
        val steps = ArrayList<PlayStep>()
        var open: ToneEvent? = null // the last tone, when it is tied into the next note
        for (n in score.notes()) {
            if (n.measure < from) continue
            val start = lead + ms(starts[n.measure] + n.onset - base)
            val end = lead + ms(starts[n.measure] + n.onset + n.wholes - base)
            steps += PlayStep(start, n.measure, n.onset)
            if (n.isRest || n.step == null || n.octave == null) { open = null; continue }
            val midi = 12 * (n.octave + 1) + SEMITONE.getValue(n.step) + n.alter + shift
            val prev = open
            if (prev != null && prev.midi == midi) {
                val merged = prev.copy(durationMs = end - prev.startMs)
                tones[tones.lastIndex] = merged
                open = merged.takeIf { n.tiedToNext }
            } else {
                val tone = ToneEvent(start, end - start, midi)
                tones += tone
                open = tone.takeIf { n.tiedToNext }
            }
        }

        val clicks = ArrayList<ClickEvent>()
        fun bar(i: Int, offsetMs: Long) {
            val beat = 1.0 / times[i].beatType
            val count = (times[i].wholes / beat + 1e-6).toInt().coerceAtLeast(1)
            for (b in 0 until count) clicks += ClickEvent(offsetMs + ms(starts[i] - base + b * beat), b == 0)
        }
        if (countIn) bar(from, 0) // one bar of the start measure's metre, ahead of the first note
        if (metronome) for (i in from until times.size) bar(i, lead)
        return PlayPlan(tones, clicks, steps, lead + ms(starts[times.size] - base), lead, from, msPerWhole, starts.toList())
    }

    /** The step current at [positionMs] (the last one that has started); null before the first. */
    fun stepAt(steps: List<PlayStep>, positionMs: Long): PlayStep? = steps.lastOrNull { it.startMs <= positionMs }

    private val SEMITONE = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
}

/** Renders a [PlayPlan] to 16-bit mono PCM: soft triangle tones with a short attack and release, plus clicks. */
object ScoreSynth {
    const val SAMPLE_RATE = 44_100

    fun render(plan: PlayPlan, notes: Boolean = true): ShortArray {
        val n = (plan.totalMs * SAMPLE_RATE / 1000).toInt() + SAMPLE_RATE / 4
        val mix = FloatArray(n)
        if (notes) for (e in plan.tones) tone(mix, e)
        for (c in plan.clicks) click(mix, c)
        return ShortArray(n) { (mix[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
    }

    private fun tone(mix: FloatArray, e: ToneEvent) {
        val first = (e.startMs * SAMPLE_RATE / 1000).toInt()
        val len = (e.durationMs * SAMPLE_RATE / 1000).toInt().coerceAtMost(mix.size - first)
        if (len <= 0) return
        val hz = 440.0 * 2.0.pow((e.midi - 69) / 12.0)
        val attack = (SAMPLE_RATE * 0.008).toInt().coerceAtMost(len / 2).coerceAtLeast(1)
        val release = (SAMPLE_RATE * 0.04).toInt().coerceAtMost(len / 2).coerceAtLeast(1)
        for (i in 0 until len) {
            val phase = (hz * i / SAMPLE_RATE) % 1.0
            val tri = (4 * abs(phase - 0.5) - 1).toFloat()
            val env = minOf(1f, i / attack.toFloat(), (len - i) / release.toFloat())
            mix[first + i] += tri * env * 0.25f
        }
    }

    private fun click(mix: FloatArray, c: ClickEvent) {
        val first = (c.startMs * SAMPLE_RATE / 1000).toInt()
        if (first < 0) return
        val hz = if (c.accent) 1600.0 else 1000.0
        val len = (SAMPLE_RATE * 0.03).toInt().coerceAtMost(mix.size - first)
        for (i in 0 until len) mix[first + i] += (sin(2 * PI * hz * i / SAMPLE_RATE) * exp(-i / (SAMPLE_RATE * 0.006)) * 0.5).toFloat()
    }
}

/** The audio output, behind a port so JVM tests need no AudioTrack. */
interface PcmPlayer {
    /** Starts [pcm] (mono, [ScoreSynth.SAMPLE_RATE]) from the beginning; [onDone] runs when it has played out. */
    fun start(pcm: ShortArray, onDone: () -> Unit)
    fun pause()
    fun resume()
    /** Stops and releases; safe to call at any time. */
    fun stop()
    /** How far playback has got, in ms from the start. */
    fun positionMs(): Long
}

/** Play, pause and stop for one run, and which note it is on. Pure logic over a [PcmPlayer]. */
class ScorePlayer(private val audio: PcmPlayer) {
    enum class State { STOPPED, PLAYING, PAUSED }

    var state: State = State.STOPPED
        private set
    private var plan: PlayPlan? = null

    fun play(plan: PlayPlan, notes: Boolean, onFinished: () -> Unit) {
        stop()
        this.plan = plan
        state = State.PLAYING
        audio.start(ScoreSynth.render(plan, notes)) { if (state != State.STOPPED) { stop(); onFinished() } }
    }

    fun pause() { if (state == State.PLAYING) { audio.pause(); state = State.PAUSED } }
    fun resume() { if (state == State.PAUSED) { audio.resume(); state = State.PLAYING } }

    fun stop() {
        if (state != State.STOPPED) audio.stop()
        state = State.STOPPED
        plan = null
    }

    /** Where the music is now (measure, whole notes into it); null when stopped or during the count-in. */
    fun position(): Pair<Int, Double>? = plan?.positionAt(audio.positionMs())

    /** The note or rest to highlight now; null when stopped or during the count-in. */
    fun current(): PlayStep? = plan?.let { p ->
        val pos = audio.positionMs()
        if (pos < p.countInMs) null else ScorePlayback.stepAt(p.steps, pos)
    }
}
