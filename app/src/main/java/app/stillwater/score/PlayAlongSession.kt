package app.stillwater.score

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The practice settings, on the play bar and on the score screen. While playing, [tempo], [metronome], [notes] and
 * [loopCountIn] take effect at once ([PlayAlongSession.updateSettings]); the others change only while stopped.
 */
data class PracticeSettings(
    val tempo: Int = 100, val metronome: Boolean = false, val countIn: Boolean = false, val notes: Boolean = true,
    /** A transposing part sounds at concert pitch (default) or as written. */
    val concert: Boolean = true,
    /** Skip bars where the part only rests (#80). */
    val skipRests: Boolean = false,
    /** Follow repeats, endings and D.S./D.C. (#76). */
    val repeats: Boolean = true,
    /** One bar of clicks before every pass of a loop (#76). */
    val loopCountIn: Boolean = false,
    /** Null uses the reference voice. */
    val voice: PracticeVoice? = null,
    val accompaniment: Boolean = false,
) {
    companion object {
        /** The settings a score opens with: its written tempo (or 100). */
        fun forScore(score: MusicXmlScore, skipRests: Boolean = false) =
            PracticeSettings(tempo = runCatching { score.settings().tempo }.getOrNull()?.coerceIn(40, 208) ?: 100, skipRests = skipRests)
    }
}

/**
 * Playing a score for practice (#75, #76): play, pause, stop, the measure to start from, seeking to a measure or note
 * while stopped or paused, a loop over a range of bars, and a tempo that can change while
 * playing. The audio is [ScorePlayer]'s port, so this is pure logic; one session serves both the original page and
 * the rendered MusicXML, and the score screen, so switching views doesn't restart the audio.
 */
class PlayAlongSession(
    private val player: ScorePlayer,
    val linked: LinkedScore,
    initial: PracticeSettings? = null,
    initialLoop: LoopRange? = null,
) {
    private val _state = MutableStateFlow(ScorePlayer.State.STOPPED)
    val state: StateFlow<ScorePlayer.State> = _state.asStateFlow()

    private val _start = MutableStateFlow(0)
    /** The measure playback starts from (0-based). */
    val start: StateFlow<Int> = _start.asStateFlow()

    private val practice = linked.score.practiceScore()

    val voices = practice.choices
    val measureCount = practice.times.size

    fun voiceChoice(voice: PracticeVoice?): PracticeVoiceChoice? =
        voices.firstOrNull { it.id == (voice ?: practice.defaultVoice) }

    private fun PracticeSettings.withAvailableVoice(): PracticeSettings {
        return copy(voice = voice?.takeIf { it in practice.tracks }, accompaniment = accompaniment && voices.size > 1)
    }

    private var requestedStart = 0 to 0.0
    /** Prepared silently while paused. Play starts this plan instead of resuming the old audio buffer. */
    private var pending: PlayPlan? = null

    private val _settings = MutableStateFlow(
        (initial ?: PracticeSettings.forScore(linked.score)).withAvailableVoice(),
    )
    val settings: StateFlow<PracticeSettings> = _settings.asStateFlow()

    private val _loop = MutableStateFlow(initialLoop?.clamped())
    /** The bars being looped, or null. */
    val loop: StateFlow<LoopRange?> = _loop.asStateFlow()

    /** Bumped on every start or seek, so viewers can tell a jump from the music moving on. */
    private val _jumps = MutableStateFlow(0)
    val jumps: StateFlow<Int> = _jumps.asStateFlow()

    /** Whether the score has repeats, endings or jumps that the Repeats setting would follow. */
    val hasJumps: Boolean = runCatching { ScorePlayback.hasJumps(linked.score) }.getOrDefault(false)

    /** Whether the part has bars that only rest, which Skip rests would leave out. */
    val hasRestBars: Boolean get() = ScorePlayback.restOnlyMeasures(practice, _settings.value.voice).isNotEmpty()

    private fun LoopRange.clamped(): LoopRange? =
        if (measureCount == 0) null else LoopRange(first.coerceIn(0, measureCount - 1), last.coerceIn(first.coerceIn(0, measureCount - 1), measureCount - 1))

    /**
     * Changes the settings. While playing or paused only the tempo, the metronome, the notes and the loop's count-in
     * can change; they take effect at once, continuing from where the music is (see [replay]).
     */
    fun updateSettings(change: (PracticeSettings) -> PracticeSettings) {
        val old = _settings.value
        val new = change(old).let { it.copy(tempo = it.tempo.coerceIn(40, 208)) }.withAvailableVoice()
        if (_state.value == ScorePlayer.State.STOPPED) { _settings.value = new; return }
        val live = old.copy(tempo = new.tempo, metronome = new.metronome, notes = new.notes, loopCountIn = new.loopCountIn)
        if (live == old) return
        _settings.value = live
        replay()
    }

    /** Loops bars [range] (null: no loop). While playing, playback continues in the loop, or goes to its start. */
    fun setLoop(range: LoopRange?) {
        val new = range?.clamped()
        if (new == _loop.value) return
        _loop.value = new
        if (_state.value != ScorePlayer.State.STOPPED) replay()
    }

    /** Selects a written bar or note while paused or stopped. An active run ignores taps. */
    fun select(measure: Int, onset: Double = 0.0): Pair<Int, Double>? {
        if (_state.value == ScorePlayer.State.PLAYING || measureCount == 0 || !onset.isFinite()) return null
        val m = measure.coerceIn(0, measureCount - 1)
        val into = onset.takeIf { it >= 0 && it < practice.times[m].wholes } ?: 0.0
        val next = plan(m, countIn = false, fromOnset = into)
        val selected = next.positionAt(next.countInMs) ?: return null
        if (_state.value == ScorePlayer.State.PAUSED) pending = next
        requestedStart = m to into
        _start.value = selected.first
        _jumps.value++
        return selected
    }

    /** Play from the chosen measure, pause, or resume. False when there's nothing to play. */
    fun playPause(): Boolean {
        when (_state.value) {
            ScorePlayer.State.PLAYING -> { player.pause(); _state.value = ScorePlayer.State.PAUSED }
            ScorePlayer.State.PAUSED -> {
                val selected = pending
                if (selected == null) player.resume() else begin(selected)
                _state.value = ScorePlayer.State.PLAYING
            }
            ScorePlayer.State.STOPPED -> {
                val selected = plan(requestedStart.first, _settings.value.countIn)
                if (selected.totalMs <= 0) return false
                begin(selected)
                _jumps.value++
            }
        }
        return true
    }

    fun stop() {
        pending = null
        player.stop()
        _state.value = ScorePlayer.State.STOPPED
    }

    /** Where the music is now: (measure, whole notes into it). Null when stopped or counting in. */
    fun position(): Pair<Int, Double>? {
        pending?.let { return it.positionAt(it.countInMs) }
        return player.position()
    }

    /** The note or rest sounding now, for the rendered view's highlight. */
    fun step(): PlayStep? {
        pending?.let { return ScorePlayback.stepAt(it.steps, it.countInMs) }
        return player.current()
    }

    /**
     * Plans again from where the music is now and restarts the audio there (a tempo change, say). The position and
     * the cursor carry on from the same bar and place in it, in a repeated bar too; there is a short gap while the
     * new audio is made and started. During a count-in it starts again from the chosen bar. Paused stays paused.
     */
    private fun replay() {
        val paused = _state.value == ScorePlayer.State.PAUSED
        val spot = pending?.let { it.locate(it.countInMs) } ?: player.locate()
        val next = plan(requestedStart.first, _settings.value.countIn, spot?.let { Resume(it.index, it.into) })
        if (next.totalMs <= 0) return
        if (paused) {
            pending = next
            _jumps.value++
        } else begin(next, compensate = true)
    }

    private fun plan(from: Int, countIn: Boolean, resume: Resume? = null, fromOnset: Double = requestedStart.second): PlayPlan {
        val s = _settings.value
        return ScorePlayback.plan(
            linked.score, s.tempo, s.concert, from, countIn, s.metronome, s.skipRests, s.repeats, _loop.value,
            s.loopCountIn, resume, voice = s.voice, accompaniment = s.accompaniment, fromOnset = fromOnset,
        )
    }

    private fun begin(plan: PlayPlan, compensate: Boolean = false) {
        pending = null
        player.play(plan, _settings.value.notes, compensate) { _state.value = ScorePlayer.State.STOPPED }
        _state.value = ScorePlayer.State.PLAYING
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
