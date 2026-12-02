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
    /** The measure it starts from and how long a whole note lasts. */
    val from: Int = 0, val msPerWhole: Double = 0.0,
    /**
     * The measures played, in order: (measure, where it starts after the count-in in whole notes, its length). With
     * skipped rest bars (#80) the timeline has gaps, each filled by a bar of clicks before the next played bar.
     */
    val bars: List<Triple<Int, Double, Double>> = emptyList(),
) {
    /**
     * Where the music is [positionMs] into this run: (measure, whole notes into it), moving continuously. Null
     * during the count-in. In a bar of clicks before a re-entry it is the coming bar, at its start.
     */
    fun positionAt(positionMs: Long): Pair<Int, Double>? {
        if (positionMs < countInMs || bars.isEmpty() || msPerWhole <= 0) return null
        val t = (positionMs - countInMs) / msPerWhole
        val i = bars.indexOfLast { it.second <= t + 1e-9 }.coerceAtLeast(0)
        val (m, start, length) = bars[i]
        val into = t - start
        if (into <= length + 1e-9) return m to into.coerceIn(0.0, length)
        // Past this bar: in the clicks leading the next played bar, or after the end.
        return bars.getOrNull(i + 1)?.let { it.first to 0.0 } ?: (m to length)
    }
}

/**
 * Turns part 1, voice 1 of a score into timed tones (#49). Pure: no audio here. [bpm] is quarter notes per minute.
 * Rests are silent, a tied note is merged into the next note of the same pitch, and a transposing part sounds at
 * concert pitch unless `concert` is false. Repeats and tempo changes aren't followed (v1). Rest-only bars can be skipped (#80).
 */
object ScorePlayback {
    fun events(score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0): List<ToneEvent> =
        plan(score, bpm, concert, fromMeasure, countIn = false, metronome = false).tones

    /**
     * The 0-based measures where the played part (part 1, voice 1) only rests, or has no notes: whole-bar rests,
     * runs of rests and the bars of a multi-measure rest. A bar that follows a note tied onward still sounds, so
     * it is not in the set.
     */
    fun restOnlyMeasures(score: MusicXmlScore): Set<Int> {
        val byMeasure = score.notes().groupBy { it.measure }
        val result = LinkedHashSet<Int>()
        var held = false // the previous bar ends in a note tied onward
        for (m in score.measureTimes().indices) {
            val notes = byMeasure[m].orEmpty()
            if (!held && notes.all { it.isRest }) result += m
            held = notes.lastOrNull()?.let { !it.isRest && it.tiedToNext } ?: false
        }
        return result
    }

    /**
     * The plan for one run. With [skipRests], bars where the part only rests ([restOnlyMeasures]) are left out: the
     * timeline closes up over them, a bar of clicks at the current tempo leads each bar that follows skipped bars (so
     * the player can come in), and trailing rests aren't played. Starting inside a rest run begins at the next
     * playing bar, with that same lead-in. [countIn] still adds its bar of clicks at the start.
     */
    fun plan(
        score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0,
        countIn: Boolean, metronome: Boolean, skipRests: Boolean = false,
    ): PlayPlan {
        val msPerWhole = 4 * 60_000.0 / bpm.coerceAtLeast(1)
        val shift = score.settings().transposition.takeIf { concert }?.let { it.chromatic + 12 * it.octave } ?: 0
        val times = score.measureTimes()
        val none = PlayPlan(emptyList(), emptyList(), emptyList(), 0, 0)
        if (times.isEmpty()) return none
        val requested = fromMeasure.coerceIn(0, times.lastIndex)
        val skipped = if (skipRests) restOnlyMeasures(score) else emptySet()
        val played = (requested until times.size).filter { it !in skipped }
        if (played.isEmpty()) return none
        val from = played.first()
        fun ms(wholes: Double) = (wholes * msPerWhole).roundToLong()

        // Where each played bar starts, in whole notes from the first one. A bar that follows skipped bars is pushed
        // back by one bar of clicks, which starts where that bar would have.
        val at = HashMap<Int, Double>()
        val leadIn = ArrayList<Int>()
        var cursor = 0.0
        var previous = from - 1
        for (m in played) {
            if (m != previous + 1 && m != from) { leadIn += m; cursor += times[m].wholes }
            at[m] = cursor
            cursor += times[m].wholes
            previous = m
        }
        val startLead = countIn || from != requested
        val lead = if (startLead) ms(times[from].wholes) else 0L

        val tones = ArrayList<ToneEvent>()
        val steps = ArrayList<PlayStep>()
        var open: ToneEvent? = null // the last tone, when it is tied into the next note
        val notes = score.notes()
        for (m in leadIn) {
            // While the clicks lead in, the coming bar's first note is already the one shown.
            val first = notes.firstOrNull { it.measure == m } ?: continue
            steps += PlayStep(lead + ms(at.getValue(m) - times[m].wholes), m, first.onset)
        }
        for (n in notes) {
            val bar = at[n.measure]
            if (bar == null) { open = null; continue }
            val start = lead + ms(bar + n.onset)
            val end = lead + ms(bar + n.onset + n.wholes)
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
        steps.sortBy { it.startMs }

        val clicks = ArrayList<ClickEvent>()
        fun bar(i: Int, startWholes: Double, offsetMs: Long) {
            val beat = 1.0 / times[i].beatType
            val count = (times[i].wholes / beat + 1e-6).toInt().coerceAtLeast(1)
            for (b in 0 until count) clicks += ClickEvent(offsetMs + ms(startWholes + b * beat), b == 0)
        }
        if (startLead) bar(from, 0.0, 0) // one bar of the first played bar's metre, ahead of it
        for (m in leadIn) bar(m, at.getValue(m) - times[m].wholes, lead)
        if (metronome) for (m in played) bar(m, at.getValue(m), lead)
        val bars = played.map { m -> Triple(m, at.getValue(m), times[m].wholes) }
        return PlayPlan(tones, clicks.sortedBy { it.startMs }, steps, lead + ms(cursor), lead, from, msPerWhole, bars)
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
