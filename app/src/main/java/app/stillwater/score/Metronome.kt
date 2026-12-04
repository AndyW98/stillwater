package app.stillwater.score

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A streaming audio output, behind a port so JVM tests need no AudioTrack (#87). */
interface PcmStream {
    /**
     * Starts pulling: [fill] gets a buffer to fill (mono, [ScoreSynth.SAMPLE_RATE]) again and again on the audio
     * thread; the output plays each buffer and stops after a buffer for which [fill] returned false.
     */
    fun start(fill: (ShortArray) -> Boolean)
    fun stop()
    /** Frames heard since the last [start]. */
    fun playedFrames(): Long
}

/**
 * The independent metronome (#87), one per screen so it keeps going while scores, sessions and views change. It owns
 * the [PracticeMixer] that playback is mixed into ([output] is the [PcmPlayer] for [ScorePlayer]) and starts or stops
 * the [PcmStream] as there is something to sound. Its on/off, tempo, metre and accent are flows for the UI; the tempo
 * is the one playback uses ([PlayAlongSession] keeps them the same).
 */
class Metronome(private val stream: PcmStream, post: (() -> Unit) -> Unit = { it() }) {
    val mixer = PracticeMixer(post)
    val output: PcmPlayer get() = mixer

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _tempo = MutableStateFlow(100)
    val tempo: StateFlow<Int> = _tempo.asStateFlow()
    private val _meter = MutableStateFlow(Meter.COMMON)
    val meter: StateFlow<Meter> = _meter.asStateFlow()
    private val _accent = MutableStateFlow(true)
    /** Beat 1 of each bar sounds higher. */
    val accent: StateFlow<Boolean> = _accent.asStateFlow()

    private val lock = Any()
    // Read without the lock by [PracticeMixer.played] (which runs under the mixer's lock), so they are volatile.
    @Volatile private var streaming = false
    @Volatile private var base = 0L
    private var released = false

    init {
        mixer.played = { if (streaming) minOf(base + stream.playedFrames(), mixer.rendered) else mixer.rendered }
        mixer.onActive = ::wake
    }

    fun setRunning(on: Boolean) { _running.value = on; mixer.setMetronome(on) }
    fun setTempo(bpm: Int) { val t = TempoInput.clamp(bpm); _tempo.value = t; mixer.setTempo(t) }
    fun setMeter(meter: Meter) { _meter.value = meter; mixer.setMeter(meter) }
    fun setAccent(on: Boolean) { _accent.value = on; mixer.setAccent(on) }

    /** The beat being heard now (for a light that follows the click), while on. */
    fun beat(): Beat? = mixer.currentBeat()

    /** Switches the clicks off and ends any run: the app going to the background. */
    fun silence() { setRunning(false); mixer.stop() }

    /** Silences everything and stops the output for good: leaving the screen. */
    fun release() {
        silence()
        synchronized(lock) { released = true; if (streaming) { streaming = false; stream.stop() } }
    }

    private fun wake() {
        synchronized(lock) {
            if (streaming || released || mixer.idle()) return
            streaming = true
            base = mixer.rendered
            stream.start { buffer ->
                synchronized(lock) {
                    mixer.render(buffer)
                    if (mixer.idle()) { streaming = false; false } else true
                }
            }
        }
    }
}
