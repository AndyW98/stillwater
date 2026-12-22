package app.stillwater.synth

import app.stillwater.score.BeatEntry
import app.stillwater.score.Metronome
import app.stillwater.score.PcmRun
import app.stillwater.score.TempoInput
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Plays a [Performance] with instrument sounds through the screen's [metronome] (#101): the same mixer, clock and
 * audio output that scores play through, so the click, coming in on a beat and handing over on a beat work alike.
 *
 * Positions are microseconds in the piece's own tempo, whatever the [speed]. Call it on the main thread.
 */
class PerformancePlayer(
    private val metronome: Metronome, private val sounds: SoundSet,
    private val focus: PlaybackFocus = PlaybackFocus.None,
    private val loading: CoroutineDispatcher = Dispatchers.IO,
) {
    enum class State { STOPPED, PLAYING, PAUSED }

    private class Run(val audio: PerformanceAudio, val pcm: PcmRun)

    private val mixer = metronome.mixer
    private val _state = MutableStateFlow(State.STOPPED)
    val state: StateFlow<State> = _state.asStateFlow()

    var performance: Performance? = null
        private set
    private var sequencer: Sequencer? = null

    /** How fast to play: 1 is the piece's own tempo, with all its changes. */
    var speed = 1.0
        private set
    var loop: PlayRange? = null
        private set

    private var run: Run? = null
    /** Until a handover is heard: the run still sounding and its audio time where [run] begins. */
    private var previous: Pair<Run, Long>? = null
    /** The place while nothing plays. */
    private var place = 0L
    private var generation = 0L
    private var pausedByFocus = false

    /** True once the piece's sounds are loaded. */
    val prepared: Boolean get() = sequencer != null

    /** Makes [piece] the one to play, stopped at its start. It plays after [prepare]. */
    fun load(piece: Performance) {
        stop()
        loop = null
        sequencer = null
        performance = piece
    }

    /** Loads the sounds the piece needs, off the main thread. Can take seconds the first time. */
    suspend fun prepare() {
        val piece = performance ?: return
        if (prepared) return
        withContext(loading) { sounds.prepare(piece.notes()) }
        if (performance === piece) sequencer = Sequencer(piece, Synth(sounds))
    }

    /** Plays from the current place. False when nothing is [prepared] or the phone doesn't allow sound now. */
    fun play(): Boolean {
        if (_state.value == State.PLAYING) return true
        if (!prepared || !focus.request(::onFocus)) return false
        pausedByFocus = false
        resume()
        return true
    }

    private fun resume() {
        val current = run
        // An unchanged run carries on; anything else was replaced while paused.
        if (_state.value == State.PAUSED && current != null) mixer.resume() else start(place)
        _state.value = State.PLAYING
    }

    fun pause() {
        pausedByFocus = false
        halt()
        focus.abandon()
    }

    private fun halt() {
        if (_state.value != State.PLAYING) return
        val at = positionMicros()
        tempoAt(at)?.let(metronome::setTempo)
        mixer.pause()
        // A handover that wasn't heard yet: start again from here rather than from where it would have begun.
        if (previous != null) drop()
        place = at
        _state.value = State.PAUSED
    }

    /** Stops and goes back to the start. */
    fun stop() {
        pausedByFocus = false
        if (_state.value == State.STOPPED) { place = 0; return }
        drop()
        place = 0
        _state.value = State.STOPPED
        focus.abandon()
    }

    /** Jumps to [micros], playing on if it was playing. With a loop, a place outside it goes to its start. */
    fun seek(micros: Long) {
        val piece = performance ?: return
        val inside = loop?.takeIf { micros !in it.start until it.end }?.start ?: micros
        place = inside.coerceIn(0, piece.durationMicros)
        if (_state.value == State.PLAYING) start(place) else drop()
    }

    /** Changes the speed without losing the place: on the next beat while playing. */
    fun setSpeed(value: Double) {
        val v = value.coerceIn(MIN_SPEED, MAX_SPEED)
        if (v == speed) return
        speed = v
        replan()
    }

    /** Repeats [range], or plays on to the end again with null. */
    fun setLoop(range: PlayRange?) {
        val duration = performance?.durationMicros ?: return
        loop = range?.takeIf { it.start < duration }?.let { it.copy(end = it.end.coerceAtMost(duration)) }
        if (_state.value != State.PLAYING) {
            loop?.let { if (place !in it.start until it.end) place = it.start }
        }
        replan()
    }

    /** Where the listener is. */
    fun positionMicros(): Long {
        val r = run?.takeIf { _state.value == State.PLAYING } ?: return place
        val ms = mixer.positionMs()
        val before = previous
        if (before != null) {
            if (ms < 0) return before.first.audio.microsAt(before.second + ms)
            previous = null
        }
        return r.audio.microsAt(ms)
    }

    /** True while playback waits for its beat on a running metronome. */
    fun waiting(): Boolean = _state.value == State.PLAYING && mixer.waiting()

    /** The app going to the background: the sound and the click stop, and the place is kept. */
    fun silence() {
        pause()
        metronome.setRunning(false)
    }

    private fun replan() {
        if (_state.value != State.PLAYING) { drop(); return }
        val sounding = run ?: return
        positionMicros() // settles a handover that has been heard
        val pending = previous
        val beat = mixer.nextRunBeatMs(SWITCH_LEAD_MS)
        when {
            beat != null -> handOver(sounding, beat)
            pending != null -> handOver(pending.first, pending.second)
            else -> start(positionMicros())
        }
    }

    private fun handOver(from: Run, atMs: Long) {
        val at = if (loop == null) from.audio.microsLeavingAt(atMs) else from.audio.microsAt(atMs)
        val next = plan(at, atMs, from) ?: return
        previous = from to atMs
        begin(next)
    }

    private fun start(micros: Long) {
        previous = null
        plan(micros)?.let(::begin)
    }

    private fun begin(next: Run) {
        run = next
        val mine = ++generation
        mixer.startRun(next.pcm) {
            if (mine == generation) { run = null; previous = null; place = 0; _state.value = State.STOPPED; focus.abandon() }
        }
    }

    private fun plan(micros: Long, switchAtMs: Long? = null, from: Run? = null): Run? {
        val audio = PerformanceAudio(sequencer ?: return null, micros, speed, loop)
        val at = audio.microsAt(0)
        tempoAt(at)?.let(metronome::setTempo)
        return Run(audio, audio.run(entryAt(at), switchAtMs, from?.pcm))
    }

    /** Ends the run without touching the state. */
    private fun drop() {
        generation++
        if (run != null) mixer.stop()
        run = null
        previous = null
    }

    /** The click's tempo at [micros], kept to what the metronome can do. */
    private fun tempoAt(micros: Long): Int? = quartersPerMinute(micros)?.let { TempoInput.clamp(it.roundToInt()) }

    /** How many quarter notes a minute are heard at [micros], at the current speed. Null for a piece without beats. */
    fun quartersPerMinute(micros: Long): Double? {
        val beats = performance?.beats.orEmpty()
        val i = beatAt(micros).coerceAtMost(beats.size - 2)
        if (i < 0) return null
        val quarter = (beats[i + 1].micros - beats[i].micros) / (beats[i].meter.beatWholes * 4)
        return if (quarter <= 0) null else 60_000_000 / quarter * speed
    }

    private fun entryAt(micros: Long): BeatEntry? {
        val beats = performance?.beats.orEmpty()
        val i = beatAt(micros)
        val beat = beats.getOrNull(i) ?: return null
        val length = beats.getOrNull(i + 1)?.let { it.micros - beat.micros } ?: return BeatEntry(beat.index, beat.meter)
        return BeatEntry(beat.index, beat.meter, (micros - beat.micros).toDouble() / length * beat.meter.beatWholes)
    }

    /** The last beat at or before [micros], or -1. */
    private fun beatAt(micros: Long): Int {
        val i = performance?.beats.orEmpty().binarySearchBy(micros) { it.micros }
        return if (i >= 0) i else -i - 2
    }

    private fun onFocus(change: PlaybackFocus.Change) {
        when (change) {
            PlaybackFocus.Change.LOST -> pause()
            PlaybackFocus.Change.LOST_BRIEFLY -> if (_state.value == State.PLAYING) { halt(); pausedByFocus = true }
            PlaybackFocus.Change.GAINED -> if (pausedByFocus) { pausedByFocus = false; if (_state.value == State.PAUSED) resume() }
        }
    }

    companion object {
        const val MIN_SPEED = 0.25
        const val MAX_SPEED = 2.0
        /** How far ahead a beat must be to hand over there. */
        private const val SWITCH_LEAD_MS = 60L
    }
}
