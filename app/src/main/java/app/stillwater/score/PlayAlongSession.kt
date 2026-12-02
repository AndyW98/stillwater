package app.stillwater.score

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The practice settings chosen on the play bar. Changed only while stopped, as in the score viewer. */
data class PracticeSettings(val tempo: Int = 100, val metronome: Boolean = false, val countIn: Boolean = false, val notes: Boolean = true)

/**
 * Playing along with a converted score on its original page (#75): play, pause, stop, the measure to start from, and
 * seeking (choosing a measure while playing restarts there, without a count-in). The audio is [ScorePlayer]'s port,
 * so this is pure logic; one session serves both views (original page and rendered MusicXML), so switching views
 * doesn't restart the audio.
 */
class PlayAlongSession(private val player: ScorePlayer, val linked: LinkedScore) {
    private val _state = MutableStateFlow(ScorePlayer.State.STOPPED)
    val state: StateFlow<ScorePlayer.State> = _state.asStateFlow()

    private val _start = MutableStateFlow(0)
    /** The measure playback starts from (0-based). */
    val start: StateFlow<Int> = _start.asStateFlow()

    private val _settings = MutableStateFlow(PracticeSettings(tempo = linked.score.settings().tempo?.coerceIn(40, 208) ?: 100))
    val settings: StateFlow<PracticeSettings> = _settings.asStateFlow()

    /** Bumped on every start or seek, so viewers can tell a jump from the music moving on. */
    private val _jumps = MutableStateFlow(0)
    val jumps: StateFlow<Int> = _jumps.asStateFlow()

    val measureCount: Int = linked.score.measureTimes().size

    fun updateSettings(change: (PracticeSettings) -> PracticeSettings) {
        if (_state.value == ScorePlayer.State.STOPPED) _settings.value = change(_settings.value).let { it.copy(tempo = it.tempo.coerceIn(40, 208)) }
    }

    /** Chooses where to start; while playing or paused, playback moves there. */
    fun select(measure: Int) {
        if (measureCount == 0) return
        val m = measure.coerceIn(0, measureCount - 1)
        _start.value = m
        when (_state.value) {
            ScorePlayer.State.STOPPED -> Unit
            ScorePlayer.State.PLAYING -> begin(m, countIn = false)
            ScorePlayer.State.PAUSED -> { begin(m, countIn = false); player.pause(); _state.value = ScorePlayer.State.PAUSED }
        }
        _jumps.value++
    }

    /** Play from the chosen measure, pause, or resume. False when there's nothing to play. */
    fun playPause(): Boolean {
        when (_state.value) {
            ScorePlayer.State.PLAYING -> { player.pause(); _state.value = ScorePlayer.State.PAUSED }
            ScorePlayer.State.PAUSED -> { player.resume(); _state.value = ScorePlayer.State.PLAYING }
            ScorePlayer.State.STOPPED -> {
                if (!begin(_start.value, _settings.value.countIn)) return false
                _jumps.value++
            }
        }
        return true
    }

    fun stop() {
        player.stop()
        _state.value = ScorePlayer.State.STOPPED
    }

    /** Where the music is now: (measure, whole notes into it). Null when stopped or counting in. */
    fun position(): Pair<Int, Double>? = if (_state.value == ScorePlayer.State.STOPPED) null else player.position()

    /** The note or rest sounding now, for the rendered view's highlight. */
    fun step(): PlayStep? = if (_state.value == ScorePlayer.State.STOPPED) null else player.current()

    private fun begin(from: Int, countIn: Boolean): Boolean {
        val s = _settings.value
        val plan = ScorePlayback.plan(linked.score, s.tempo, concert = true, fromMeasure = from, countIn = countIn, metronome = s.metronome)
        if (plan.totalMs <= 0) return false
        player.play(plan, s.notes) { _state.value = ScorePlayer.State.STOPPED }
        _state.value = ScorePlayer.State.PLAYING
        return true
    }
}

/** One measure on the play bar: its number, page, and whether a new page or line starts with it. */
data class BarCell(val index: Int, val page: Int?, val newPage: Boolean, val newLine: Boolean, val tracking: Tracking)

/** The play bar's measures and the arithmetic of tapping and dragging along it (#75). */
object PlayBar {
    /** Every measure in order, with page and line breaks from the map (none without one). */
    fun cells(count: Int, playAlong: PlayAlong?): List<BarCell> = List(count) { i ->
        val page = playAlong?.pageOf(i)
        val prevPage = if (i == 0) null else playAlong?.pageOf(i - 1)
        val line = playAlong?.lineOf(i) ?: -1
        val prevLine = if (i == 0) -1 else playAlong?.lineOf(i - 1) ?: -1
        BarCell(
            index = i, page = page,
            newPage = i > 0 && page != null && page != prevPage,
            newLine = i > 0 && page != null && (page != prevPage || (line >= 0 && line != prevLine)),
            tracking = playAlong?.levels?.getOrNull(i) ?: Tracking.NONE,
        )
    }

    /** The measure under [fraction] (0..1) of the bar's length, each measure an equal slice. */
    fun measureAt(fraction: Float, count: Int): Int = if (count <= 0) 0 else (fraction * count).toInt().coerceIn(0, count - 1)

    /** Where to draw the playing position: the middle of the measure's slice, moved on by how far into it the music is. */
    fun fractionOf(measure: Int, into: Double, length: Double, count: Int): Float {
        if (count <= 0) return 0f
        val f = if (length <= 0) 0.0 else (into / length).coerceIn(0.0, 1.0)
        return ((measure + f) / count).toFloat().coerceIn(0f, 1f)
    }

    /** Which measure numbers to label so they don't crowd: every [labelEvery]th, chosen so each label has room. */
    fun labelEvery(count: Int, widthPx: Float, labelPx: Float): Int {
        if (count <= 0 || widthPx <= 0) return 1
        val per = widthPx / count
        return listOf(1, 2, 4, 5, 10, 20, 25, 50, 100).firstOrNull { it * per >= labelPx } ?: 100
    }
}
