package app.stillwater.score

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** One tone to sound: [midi] note number from [startMs] for [durationMs], at relative [gain]. */
data class ToneEvent(val startMs: Long, val durationMs: Long, val midi: Int, val gain: Float = 1f)

/** A metronome click at [startMs]; [accent] on beat 1. */
data class ClickEvent(val startMs: Long, val accent: Boolean)

/** The note or rest at ([measure], [onset] whole notes) is current from [startMs]: drives the viewer's highlight. */
data class PlayStep(val startMs: Long, val measure: Int, val onset: Double)

/** Bars [first]..[last] (0-based, written measures, inclusive) to repeat while practising (#76). */
data class LoopRange(val first: Int, val last: Int) {
    init { require(first <= last) { "A loop runs from its first bar to a later or equal one" } }
    companion object {
        /** The range between two bars in either order. */
        fun between(a: Int, b: Int) = LoopRange(minOf(a, b), maxOf(a, b))
    }
}

/**
 * Where a run continues from: [index] into the played order ([PlayOrder]) and [onset] whole notes into that measure.
 * Used to re-plan while playing (a tempo change) without losing the place, even in a repeated measure.
 */
data class Resume(val index: Int, val onset: Double)

/** Where the music is: the [index] into the played order, the written [measure] and whole notes [into] it. */
data class PlaySpot(val index: Int, val measure: Int, val into: Double)

/** Everything to sound for one run, timed from the start of the count-in (or of the first note without one). */
data class PlayPlan(
    val tones: List<ToneEvent>, val clicks: List<ClickEvent>, val steps: List<PlayStep>,
    val totalMs: Long, val countInMs: Long,
    /** The measure it starts from and how long a whole note lasts. */
    val from: Int = 0, val msPerWhole: Double = 0.0,
    /**
     * The measures played, in order: (measure, where it starts after the count-in in whole notes, its length). With
     * skipped rest bars (#80) the timeline has gaps, each filled by a bar of clicks before the next played bar. A
     * written measure that is repeated has an entry for each time it is played.
     */
    val bars: List<Triple<Int, Double, Double>> = emptyList(),
    /** For each of [bars], its index in the played order ([PlayOrder]). */
    val indexes: List<Int> = emptyList(),
    /**
     * Looping (#76): when the audio reaches [totalMs] it goes back to this time and plays on to [totalMs] again,
     * for ever. -1 when the run plays once.
     */
    val loopStartMs: Long = -1,
) {
    val loops: Boolean get() = loopStartMs in 0 until totalMs

    /** [positionMs] as a time in the plan: past the end of a looping plan it wraps into the loop. */
    fun fold(positionMs: Long): Long =
        if (!loops || positionMs < totalMs) positionMs else loopStartMs + (positionMs - loopStartMs) % (totalMs - loopStartMs)

    /**
     * Where the music is [positionMs] into this run: the played-order index, the written measure and whole notes into
     * it, moving continuously (and wrapping with the loop). Null during the count-in. In a bar of clicks before an
     * entry (a re-entry after skipped bars, or a loop's count-in) it is the coming bar, at its start.
     */
    fun locate(positionMs: Long): PlaySpot? {
        val pos = fold(positionMs)
        if (pos < countInMs || bars.isEmpty() || msPerWhole <= 0) return null
        val t = (pos - countInMs) / msPerWhole
        val i = bars.indexOfLast { it.second <= t + 1e-9 }.coerceAtLeast(0)
        val (m, start, length) = bars[i]
        val into = t - start
        if (into <= length + 1e-9) return PlaySpot(indexes.getOrElse(i) { i }, m, into.coerceIn(0.0, length))
        // Past this bar: in the clicks leading the next played bar, or after the end.
        return bars.getOrNull(i + 1)?.let { PlaySpot(indexes.getOrElse(i + 1) { i + 1 }, it.first, 0.0) }
            ?: PlaySpot(indexes.getOrElse(i) { i }, m, length)
    }

    /** [locate] as (written measure, whole notes into it). */
    fun positionAt(positionMs: Long): Pair<Int, Double>? = locate(positionMs)?.let { it.measure to it.into }
}

/**
 * Turns the selected voice and optional accompaniment into timed tones (#49, #76). The tempo is in
 * quarter notes per minute.
 * Rests are silent, a tied note is merged into the next note of the same pitch, and a transposing part sounds at
 * concert pitch unless `concert` is false. Rest-only bars can be skipped (#80); repeats, endings and D.S./D.C. are
 * followed ([PlayOrder]) and a range of bars can be looped (#76). Tempo changes written in the score aren't followed.
 */
object ScorePlayback {
    fun events(score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0): List<ToneEvent> =
        plan(score, bpm, concert, fromMeasure, countIn = false, metronome = false, repeats = false).tones

    /** The written measures where the selected voice only rests or has no notes. */
    fun restOnlyMeasures(score: MusicXmlScore): Set<Int> = restOnlyMeasures(score.practiceScore())

    internal fun restOnlyMeasures(score: PracticeScore, voice: PracticeVoice? = null): Set<Int> {
        val track = score.track(voice ?: score.defaultVoice)
        val result = LinkedHashSet<Int>()
        var held = false
        for ((measure, time) in score.times.withIndex()) {
            val notes = track[measure].orEmpty()
            if (!held && notes.none { it.midi != null }) result += measure
            held = notes.any { it.midi != null && it.tieStart && it.onset + it.wholes >= time.wholes - 1e-9 }
        }
        return result
    }

    /** Whether the score has anything [PlayOrder] would follow: a repeat, an ending or a jump. */
    fun hasJumps(score: MusicXmlScore): Boolean = score.measureMarks().any { it != MeasureMarks() }

    /**
     * The plan for one run.
     *
     * - [repeats]: follow repeat barlines, endings and D.S./D.C. ([PlayOrder]); a repeated measure is played, timed and
     *   reported each time. [fromMeasure] starts at its first appearance in that order, [fromOnset] whole notes into it.
     * - [skipRests]: bars where the part only rests ([restOnlyMeasures]) are left out; the timeline closes up over
     *   them, a bar of clicks at the current tempo leads each bar that follows skipped bars (so the player can come
     *   in), and trailing rests aren't played. Starting inside a rest run begins at the next playing bar, with that
     *   same lead-in.
     * - [loop]: repeat the selected written bars in played order, including each occurrence of a selected bar.
     *   The run starts at [fromMeasure] when it is inside the loop (the first pass is then partial) or at the loop's
     *   start. With
     *   [loopCountIn] one bar of clicks leads every pass, the first included; [countIn] otherwise leads the first
     *   pass only. The plan holds the start-up and one pass; [PlayPlan.loopStartMs] says where the audio goes back to.
     * - [resume]: continue from this place (a played-order index and onset) instead of [fromMeasure], with no count-in:
     *   how a tempo change keeps the position.
     * - [voice]: the part and voice to practise, defaulting to the score's first voice.
     * - [accompaniment]: sound other voices underneath the selected one at a lower level.
     */
    fun plan(
        score: MusicXmlScore, bpm: Int, concert: Boolean = true, fromMeasure: Int = 0,
        countIn: Boolean, metronome: Boolean, skipRests: Boolean = false,
        repeats: Boolean = true, loop: LoopRange? = null, loopCountIn: Boolean = false, resume: Resume? = null,
        voice: PracticeVoice? = null, accompaniment: Boolean = false, fromOnset: Double = 0.0,
    ): PlayPlan {
        val msPerWhole = 4 * 60_000.0 / bpm.coerceAtLeast(1)
        val practice = score.practiceScore()
        val focus = voice?.takeIf { it in practice.tracks } ?: practice.defaultVoice
        val times = practice.times
        val none = PlayPlan(emptyList(), emptyList(), emptyList(), 0, 0)
        if (times.isEmpty()) return none
        val order = if (repeats) PlayOrder.of(score) else times.indices.toList()
        if (order.isEmpty()) return none
        val skipped = if (skipRests) restOnlyMeasures(practice, focus) else emptySet()
        fun played(idx: Int) = order[idx] !in skipped
        fun ms(wholes: Double) = (wholes * msPerWhole).roundToLong()

        val loopBars = loop?.let { range ->
            val first = range.first.coerceIn(0, times.lastIndex)
            first..range.last.coerceIn(first, times.lastIndex)
        }
        val loopIndices = loopBars?.let { bars -> order.indices.filter { order[it] in bars }.ifEmpty { null } }
        val requested = fromMeasure.coerceIn(0, times.lastIndex)
        val exactIndex = order.indexOf(requested)
        var startIdx = resume?.index?.coerceIn(0, order.lastIndex)
            ?: if (exactIndex >= 0) exactIndex else order.indexOfFirst { it > requested }
        if (startIdx < 0) return none
        var onset = resume?.onset ?: if (order[startIdx] == requested) fromOnset else 0.0
        if (loopIndices != null && startIdx !in loopIndices) { startIdx = loopIndices.first(); onset = 0.0 }

        // The head plays once (a partial first pass, or everything up to a loop). The loop body can include several
        // occurrences of a written bar.
        val head = when {
            loopIndices == null -> (startIdx..order.lastIndex).filter(::played)
            resume == null && onset == 0.0 && startIdx == loopIndices.first() -> emptyList()
            else -> loopIndices.filter { it >= startIdx && played(it) }
        }
        val body = loopIndices?.filter(::played).orEmpty()
        if (loopIndices != null && body.isEmpty()) return none
        if (head.isEmpty() && body.isEmpty()) return none
        // Leaving out a bar outside the loop does not add count-in clicks.
        val bodyLead = loopIndices != null && (loopCountIn || !played(loopIndices.first()) || !played(loopIndices.last()))
        fun skippedRestBetween(before: Int, after: Int) = (before + 1 until after).any { index ->
            !played(index) && (loopIndices == null || order[index] in checkNotNull(loopBars))
        }

        class Entry(val idx: Int, val measure: Int, var lead: Boolean)
        val entries = ArrayList<Entry>()
        fun add(run: List<Int>, first: Boolean) = run.forEachIndexed { k, idx ->
            entries += Entry(idx, order[idx], if (k == 0) first else skippedRestBetween(run[k - 1], idx))
        }
        add(head, false)
        val bodyStart = entries.size
        add(body, bodyLead)
        if (resume != null) entries[0].lead = false
        val first = entries[0]
        val firstOnset = if (first.idx == startIdx) onset else 0.0

        // The first bar of clicks: a count-in, or leading a start inside a rest run.
        val startLead = when {
            resume != null -> false
            head.isEmpty() -> countIn && !bodyLead
            else -> countIn || head.first() != startIdx
        }
        val lead = if (startLead) ms(times[first.measure].wholes) else 0L

        // Where each entry starts, in whole notes from the first one. An entry that follows skipped bars (or leads a
        // loop pass) is pushed back by one bar of clicks, which starts where that bar would have.
        val at = DoubleArray(entries.size)
        val leadAt = DoubleArray(entries.size) { Double.NaN }
        var cursor = 0.0 - firstOnset
        var loopStartWholes = -1.0
        for ((k, e) in entries.withIndex()) {
            if (loopIndices != null && k == bodyStart) loopStartWholes = cursor
            if (e.lead) { leadAt[k] = cursor; cursor += times[e.measure].wholes }
            at[k] = cursor
            cursor += times[e.measure].wholes
        }

        val steps = ArrayList<PlayStep>()
        // The visual mapping and editor refer to the score's reference voice even when another voice sounds.
        val reference = practice.track(practice.defaultVoice)
        for ((k, e) in entries.withIndex()) {
            val notes = reference[e.measure].orEmpty().filterNot { it.chord }
            if (!leadAt[k].isNaN()) notes.firstOrNull()?.let { steps += PlayStep(lead + ms(leadAt[k]), e.measure, it.onset) }
            for (n in notes) {
                val from = at[k] + n.onset
                if (from + n.wholes > 1e-9) steps += PlayStep(lead + ms(max(from, 0.0)), e.measure, n.onset)
            }
        }
        steps.sortBy { it.startMs }

        val focusTrack = practice.track(focus)
        // In written pitch, raise or lower the backing by the same interval as the focus so the harmony still fits.
        var focusTranspose = 0
        val pitchByMeasure = times.indices.map {
            focusTranspose = focusTrack[it]?.firstOrNull()?.transpose ?: focusTranspose
            focusTranspose
        }
        val voices = if (accompaniment) practice.tracks.keys else setOfNotNull(focus)
        val backingGain = (0.5 / sqrt((voices.size - 1).coerceAtLeast(1).toDouble())).toFloat()
        val tones = ArrayList<ToneEvent>()
        for (trackId in voices) {
            val track = practice.track(trackId)
            val gain = if (trackId == focus) 1f else backingGain
            val ties = mutableMapOf<Int, Int>()
            var previous = -2
            for ((k, e) in entries.withIndex()) {
                if (e.lead || previous + 1 != e.measure || (loopIndices != null && k == bodyStart)) ties.clear()
                previous = e.measure
                for (note in track[e.measure].orEmpty()) {
                    val written = note.midi ?: continue
                    val from = at[k] + note.onset
                    val to = from + note.wholes
                    if (to <= 1e-9) continue
                    val start = lead + ms(max(from, 0.0))
                    val end = lead + ms(to)
                    val shift = when {
                        concert -> note.transpose
                        trackId == focus -> 0
                        else -> note.transpose - pitchByMeasure[e.measure]
                    }
                    val midi = written + shift
                    if (midi !in 0..127) continue
                    val previousTie = ties.remove(midi)?.takeIf { i ->
                        note.tieStop && tones[i].startMs + tones[i].durationMs == start
                    }
                    val index = previousTie ?: tones.size
                    if (previousTie == null) {
                        tones += ToneEvent(start, end - start, midi, gain)
                    } else {
                        tones[index] = tones[index].copy(durationMs = end - tones[index].startMs)
                    }
                    if (note.tieStart) ties[midi] = index
                }
            }
        }
        tones.sortBy { it.startMs }

        val clicks = ArrayList<ClickEvent>()
        fun bar(measure: Int, startWholes: Double, offsetMs: Long) {
            val beat = 1.0 / times[measure].beatType
            val count = (times[measure].wholes / beat + 1e-6).toInt().coerceAtLeast(1)
            for (b in 0 until count) {
                val t = startWholes + b * beat
                if (t >= -1e-9) clicks += ClickEvent(offsetMs + ms(max(t, 0.0)), b == 0)
            }
        }
        if (startLead) bar(first.measure, 0.0, 0) // one bar of the first played bar's metre, ahead of it
        for ((k, e) in entries.withIndex()) {
            if (!leadAt[k].isNaN()) bar(e.measure, leadAt[k], lead)
            if (metronome) bar(e.measure, at[k], lead)
        }
        val bars = entries.mapIndexed { k, e -> Triple(e.measure, at[k], times[e.measure].wholes) }
        return PlayPlan(
            tones, clicks.sortedBy { it.startMs }, steps, lead + ms(cursor), lead, first.measure, msPerWhole, bars,
            entries.map { it.idx }, if (loopIndices != null) lead + ms(loopStartWholes) else -1,
        )
    }

    /** The step current at [positionMs] (the last one that has started); null before the first. */
    fun stepAt(steps: List<PlayStep>, positionMs: Long): PlayStep? = steps.lastOrNull { it.startMs <= positionMs }
}

/** Renders a [PlayPlan] to 16-bit mono PCM: soft triangle tones with a short attack and release, plus clicks. */
object ScoreSynth {
    const val SAMPLE_RATE = 44_100

    /** A looping plan is exactly its length, so the audio can wrap without a gap; others end with a short tail. */
    fun render(plan: PlayPlan, notes: Boolean = true): ShortArray {
        val n = frameOf(plan.totalMs) + if (plan.loops) 0 else SAMPLE_RATE / 4
        val mix = FloatArray(n)
        if (notes) for (e in plan.tones) tone(mix, e)
        for (c in plan.clicks) click(mix, c)
        return ShortArray(n) { (mix[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
    }

    fun frameOf(ms: Long): Int = (ms * SAMPLE_RATE / 1000).toInt()

    private fun tone(mix: FloatArray, e: ToneEvent) {
        val first = (e.startMs * SAMPLE_RATE / 1000).toInt()
        val len = (e.durationMs * SAMPLE_RATE / 1000).toInt().coerceAtMost(mix.size - first)
        if (len <= 0) return
        val hz = 440.0 * 2.0.pow((e.midi - 69) / 12.0)
        val gain = 0.25f * e.gain
        val attack = (SAMPLE_RATE * 0.008).toInt().coerceAtMost(len / 2).coerceAtLeast(1)
        val release = (SAMPLE_RATE * 0.04).toInt().coerceAtMost(len / 2).coerceAtLeast(1)
        for (i in 0 until len) {
            val phase = (hz * i / SAMPLE_RATE) % 1.0
            val tri = (4 * abs(phase - 0.5) - 1).toFloat()
            val env = minOf(1f, i / attack.toFloat(), (len - i) / release.toFloat())
            mix[first + i] += tri * env * gain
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
    /**
     * Starts [pcm] and, when it reaches its end, goes back to frame [loopFromFrame] and plays on to the end again, for
     * ever and without a gap ([onDone] never runs). A port that can't loop plays [pcm] once.
     */
    fun start(pcm: ShortArray, loopFromFrame: Int, onDone: () -> Unit) = start(pcm, onDone)
    fun pause()
    fun resume()
    /** Stops and releases; safe to call at any time. */
    fun stop()
    /** How far playback has got, in ms from the start (a looping player may keep counting past the end, or wrap). */
    fun positionMs(): Long
}

/** Play, pause and stop for one run, and which note it is on. Pure logic over a [PcmPlayer]. */
class ScorePlayer(
    private val audio: PcmPlayer,
    /** The clock for [play]'s `compensate`, in ms. */
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    enum class State { STOPPED, PLAYING, PAUSED }

    var state: State = State.STOPPED
        private set
    private var plan: PlayPlan? = null
    private var playbackGeneration = 0L
    /** Plan time of the first audio frame (a run that started part-way in), and where a loop begins in audio time. */
    private var skipMs = 0L
    private var loopFromAudioMs = -1L

    /**
     * Plays [plan] from its start. With [compensate] (restarting a run that was already playing, as a tempo change
     * does) the time it takes to render the audio is skipped, so the music resumes where it would have been rather
     * than that much late; the restart itself still leaves a short gap.
     */
    fun play(plan: PlayPlan, notes: Boolean, compensate: Boolean = false, onFinished: () -> Unit) {
        val began = now()
        val oldAudio = state != State.STOPPED
        val full = ScoreSynth.render(plan, notes)
        // The old audio keeps sounding until the new is ready.
        val skip = if (compensate && oldAudio) (now() - began).coerceAtLeast(0) else 0L
        val generation = ++playbackGeneration
        if (oldAudio) audio.stop()
        this.plan = plan
        state = State.PLAYING
        val done: () -> Unit = {
            if (generation == playbackGeneration) { stop(); onFinished() }
        }
        val skipFrames = ScoreSynth.frameOf(skip).coerceIn(0, full.size)
        skipMs = skip
        if (!plan.loops) {
            loopFromAudioMs = -1
            audio.start(if (skipFrames == 0) full else full.copyOfRange(skipFrames, full.size), done)
            return
        }
        val loopFrame = ScoreSynth.frameOf(plan.loopStartMs)
        if (skipFrames <= loopFrame) {
            loopFromAudioMs = plan.loopStartMs - skip
            audio.start(full.copyOfRange(skipFrames, full.size), loopFrame - skipFrames, done)
        } else {
            // Already inside the loop: the rest of this pass, then the whole loop again.
            val rest = full.copyOfRange(skipFrames, full.size)
            loopFromAudioMs = plan.totalMs - skip
            skipMs = skip
            audio.start(rest + full.copyOfRange(loopFrame, full.size), rest.size, done)
        }
    }

    fun pause() { if (state == State.PLAYING) { audio.pause(); state = State.PAUSED } }
    fun resume() { if (state == State.PAUSED) { audio.resume(); state = State.PLAYING } }

    fun stop() {
        playbackGeneration++
        val wasPlaying = state != State.STOPPED
        state = State.STOPPED
        plan = null
        if (wasPlaying) audio.stop()
    }

    /** The plan time for the audio's position: past a loop's end it wraps. */
    private fun planTime(p: PlayPlan): Long {
        val a = audio.positionMs()
        if (!p.loops || loopFromAudioMs < 0 || a < loopFromAudioMs) return skipMs + a
        return p.loopStartMs + (a - loopFromAudioMs) % (p.totalMs - p.loopStartMs)
    }

    /** Where the music is now; null when stopped or during the count-in. */
    fun locate(): PlaySpot? = plan?.let { it.locate(planTime(it)) }

    /** Where the music is now (measure, whole notes into it); null when stopped or during the count-in. */
    fun position(): Pair<Int, Double>? = locate()?.let { it.measure to it.into }

    /** The note or rest to highlight now; null when stopped or during the count-in. */
    fun current(): PlayStep? = plan?.let { p ->
        val pos = planTime(p)
        if (pos < p.countInMs) null else ScorePlayback.stepAt(p.steps, pos)
    }
}
