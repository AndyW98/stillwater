package app.stillwater.score

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The practice settings, on the play bar and on the score screen. While playing, [tempo], [metronome], [notes] and
 * [loopCountIn] take effect at once ([PlayAlongSession.updateSettings]); the others change only while stopped.
 * [tempo] is shared with the [Metronome], and [metronome] is its on/off switch (#87): one metronome, which clicks
 * whether or not the music plays.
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
    /** Playback-only transposition and per-part instrument overrides (#108, #124); never touches the file. */
    val transposition: ScoreTransposition = ScoreTransposition(),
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
    /**
     * The screen's independent metronome (#87); [player]'s audio must be its [Metronome.output]. Playback then comes
     * in on its beats. Null: a plain output, where the metronome is the plan's own clicks (sounding only with the music).
     */
    val metronome: Metronome? = null,
) {
    private val _state = MutableStateFlow(ScorePlayer.State.STOPPED)
    val state: StateFlow<ScorePlayer.State> = _state.asStateFlow()

    private val _start = MutableStateFlow(0)
    /** The measure playback starts from (0-based). */
    val start: StateFlow<Int> = _start.asStateFlow()

    private val practice = linked.score.practiceScore()

    val voices = practice.choices
    /** What sounds before a voice is chosen: one part, or every staff of a grand-staff instrument (#112). */
    val defaultGroupLabel = practice.defaultGroupLabel
    val offersAccompaniment = !practice.alternatives && voices.size > 1
    val measureCount = practice.times.size

    /** Each part's instrument data as the file states it (#124). */
    val instruments: List<PartInstrument> = practice.instruments

    /** The part the transposition controls speak for: the one being practised. */
    fun focusPart(voice: PracticeVoice? = _settings.value.voice): Int = (voice ?: practice.defaultVoice)?.part ?: 0

    /** Changes the playback transposition; it takes effect at once, even while playing (#108). */
    fun setTransposition(change: (ScoreTransposition) -> ScoreTransposition) =
        updateSettings { it.copy(transposition = change(it.transposition)) }

    /** Applies a score's saved transposition to a session that is still at the original. */
    fun restoreTransposition(saved: ScoreTransposition) {
        if (_settings.value.transposition.isOriginal && !saved.isOriginal) setTransposition { saved }
    }

    /**
     * How far the practised part's written pitches move when played now: the file's `<transpose>` (or the override that
     * replaces it) plus the adjustment, at concert pitch; only the adjustment when set to sound as written.
     */
    fun soundingOffset(settings: PracticeSettings = _settings.value): Int {
        val part = focusPart(settings.voice)
        val instrument = instruments.getOrNull(part)
        if (instrument?.percussion == true) return 0
        return if (settings.concert) settings.transposition.effectiveFor(instrument, part) else settings.transposition.adjustment
    }

    fun voiceChoice(voice: PracticeVoice?): PracticeVoiceChoice? =
        voices.firstOrNull { it.id == (voice ?: practice.defaultVoice) }
            ?: voices.firstOrNull { it.id.copy(staff = null) == (voice ?: practice.defaultVoice) }

    /** Written staff for the cursor. Secondary selections use a measure marker where note identity is uncertain. */
    internal fun trackingStaff(voice: PracticeVoice?): Pair<Int, Int> {
        val track = voice ?: practice.defaultVoice ?: return 0 to 1
        return track.part to (track.staff ?: practice.staves[track]?.minOrNull() ?: 1)
    }

    internal fun tracksReferenceNotes(voice: PracticeVoice?): Boolean =
        trackingStaff(voice) == (0 to 1) && (voice ?: practice.defaultVoice)?.voice == "1"

    internal fun renderedStaffIndex(voice: PracticeVoice?): Int {
        val (part, staff) = trackingStaff(voice)
        return practice.partStaffCounts.take(part).sum() + staff - 1
    }

    private fun PracticeSettings.withAvailableVoice(): PracticeSettings {
        return copy(voice = voice?.takeIf { practice.contains(it) }, accompaniment = accompaniment && offersAccompaniment)
    }

    private var requestedStart = 0 to 0.0
    /** Prepared silently while paused. Play starts this plan instead of resuming the old audio buffer. */
    private var pending: PlayPlan? = null

    private val _settings = MutableStateFlow(
        (initial ?: PracticeSettings.forScore(linked.score)).withAvailableVoice().let { s ->
            // A metronome already ticking keeps its tempo; otherwise it takes this score's.
            val m = metronome ?: return@let s
            if (m.running.value) s.copy(metronome = true, tempo = m.tempo.value) else s.copy(metronome = false)
        },
    )
    val settings: StateFlow<PracticeSettings> = _settings.asStateFlow()

    init {
        metronome?.let { m ->
            m.setTempo(_settings.value.tempo)
            m.setMeter(BeatMath.meterOf(practice.times, 0))
        }
    }

    /** Whether playback lines up with a running metronome (#87). */
    private val synced: Boolean get() = player.sync != null && metronome?.running?.value == true

    private val _loop = MutableStateFlow(initialLoop?.clamped())
    /** The bars being looped, or null. */
    val loop: StateFlow<LoopRange?> = _loop.asStateFlow()

    /** Bumped on every start or seek, so viewers can tell a jump from the music moving on. */
    private val _jumps = MutableStateFlow(0)
    val jumps: StateFlow<Int> = _jumps.asStateFlow()

    /** Whether the score has repeats, endings or jumps that the Repeats setting would follow. */
    val hasJumps: Boolean = runCatching { ScorePlayback.hasJumps(linked.score) }.getOrDefault(false)

    /** Whether the part has bars that only rest, which Skip rests would leave out. */
    val hasRestBars: Boolean
        get() = ScorePlayback.restOnlyMeasures(practice, practice.focusVoices(_settings.value.voice)).isNotEmpty()

    private fun LoopRange.clamped(): LoopRange? =
        if (measureCount == 0) null else LoopRange(first.coerceIn(0, measureCount - 1), last.coerceIn(first.coerceIn(0, measureCount - 1), measureCount - 1))

    /**
     * Changes the settings. While playing or paused only the tempo, the metronome, the notes and the loop's count-in
     * can change; they take effect at once, continuing from where the music is (see [replay]).
     */
    fun updateSettings(change: (PracticeSettings) -> PracticeSettings) {
        val old = _settings.value
        val new = change(old).let { it.copy(tempo = TempoInput.clamp(it.tempo)) }.withAvailableVoice()
        metronome?.let { m ->
            if (new.tempo != old.tempo) m.setTempo(new.tempo)
            if (new.metronome != old.metronome) m.setRunning(new.metronome)
        }
        if (_state.value == ScorePlayer.State.STOPPED) { _settings.value = new; return }
        val live = old.copy(
            tempo = new.tempo, metronome = new.metronome, notes = new.notes, loopCountIn = new.loopCountIn,
            transposition = new.transposition,
        )
        if (live == old) return
        _settings.value = live
        // The metronome switching on or off never touches the music (#87): the mixer sounds the clicks or not.
        if (player.sync != null && live.copy(metronome = old.metronome) == old) return
        replay()
    }

    /** Switches the metronome on or off; it keeps going while stopped or paused (#87). */
    fun setMetronome(on: Boolean) = updateSettings { it.copy(metronome = on) }

    /** True while playback waits for the metronome's beat to come in on (#87). */
    fun waiting(): Boolean = player.waiting()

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
        metronome?.setMeter(BeatMath.meterOf(practice.times, selected.first))
        _jumps.value++
        return selected
    }

    /** Play from the chosen measure, pause, or resume. False when there's nothing to play. */
    fun playPause(): Boolean {
        when (_state.value) {
            ScorePlayer.State.PLAYING -> { player.pause(); _state.value = ScorePlayer.State.PAUSED }
            ScorePlayer.State.PAUSED -> {
                // With the metronome on, a resume comes back in on the beat it paused in (the mixer does that).
                val selected = pending
                if (selected == null) player.resume() else begin(selected, entry = entryFor(selected))
                _state.value = ScorePlayer.State.PLAYING
            }
            ScorePlayer.State.STOPPED -> {
                // A running metronome is the count-in: with Count-in on, the music waits a bar of it first.
                val countIn = _settings.value.countIn
                val selected = plan(requestedStart.first, countIn && !synced)
                if (selected.totalMs <= 0) return false
                begin(selected, entry = entryFor(selected, leadBars = if (countIn) 1 else 0))
                _jumps.value++
            }
        }
        return true
    }

    /** Stops the music; the metronome carries on (#87). */
    fun stop() {
        pending = null
        player.stop()
        _state.value = ScorePlayer.State.STOPPED
        metronome?.setMeter(BeatMath.meterOf(practice.times, _start.value))
    }

    /** Stops the music and the metronome: leaving the score or going to the background. */
    fun silence() {
        stop()
        if (_settings.value.metronome) setMetronome(false)
    }

    /** Where the music is now: (measure, whole notes into it). Null when stopped or counting in. */
    fun position(): Pair<Int, Double>? {
        pending?.let { return it.positionAt(it.countInMs) }
        return player.position()
    }

    /** The bars being played, in order, and which the music is on (#60). Null when stopped or counting in. */
    fun bars(): PlayedBars? {
        pending?.let { return it.barsAt(it.countInMs) }
        return player.bars()
    }

    /** The note, rest or bar sounding now, for the rendered view's highlight. */
    fun step(): PlayStep? {
        pending?.let { return it.highlightAt(it.countInMs) }
        return player.current()
    }

    /**
     * What to highlight when something else plays this score (its MIDI, #102) and is [into] whole notes into
     * [measure]: the last note or rest of the practised voice that has started there, or the bar before any has.
     */
    fun stepAt(measure: Int, into: Double): PlayStep {
        val voice = _settings.value.voice?.takeIf(practice::contains) ?: practice.defaultVoice
        val onset = practice.track(voice)[measure].orEmpty().lastOrNull { !it.chord && it.onset <= into + 1e-3 }?.onset
        return PlayStep(0, measure, onset ?: 0.0)
    }

    /**
     * Plans again from where the music is now and restarts the audio there (a tempo change, say). The position and
     * the cursor carry on from the same bar and place in it, in a repeated bar too; there is a short gap while the
     * new audio is made and started. During a count-in it starts again from the chosen bar. Paused stays paused.
     */
    private fun replay() {
        val paused = _state.value == ScorePlayer.State.PAUSED
        val spot = pending?.let { it.locate(it.countInMs) } ?: player.locate()
        if (!paused && player.sync != null && !player.waiting()) {
            // Over the metronome's mixer: plan from where the music will be at its next beat and hand over there,
            // with no gap; the click changes tempo at that same beat (#87).
            player.nextBeat()?.let { (at, there) ->
                if (there == null) return@let
                val next = plan(requestedStart.first, false, Resume(there.index, there.into))
                if (next.totalMs <= 0) return
                begin(next, switchAtMs = at)
                return
            }
        }
        val countIn = _settings.value.countIn && !synced
        val next = plan(requestedStart.first, countIn, spot?.let { Resume(it.index, it.into) })
        if (next.totalMs <= 0) return
        if (paused) {
            pending = next
            _jumps.value++
        } else if (player.sync != null) begin(next, entry = entryFor(next)) else begin(next, compensate = true)
    }

    /** How [plan] comes in on the running metronome, or null when it isn't running (#87). */
    private fun entryFor(plan: PlayPlan, leadBars: Int = 0): BeatEntry? {
        if (!synced) return null
        // A plan that starts with a bar of clicks (a lead-in before skipped rests) comes in on that bar's downbeat.
        if (plan.countInMs > 0) return BeatEntry(0, BeatMath.meterOf(practice.times, plan.from), 0.0, leadBars)
        val spot = plan.locate(0) ?: return null
        return BeatMath.entry(practice.times, spot.measure, spot.into, leadBars)
    }

    private fun plan(from: Int, countIn: Boolean, resume: Resume? = null, fromOnset: Double = requestedStart.second): PlayPlan {
        val s = _settings.value
        // The beat clicks are always planned; whether they sound is the metronome switch's business.
        return ScorePlayback.plan(
            linked.score, s.tempo, s.concert, from, countIn, true, s.skipRests, s.repeats, _loop.value,
            s.loopCountIn, resume, voice = s.voice, accompaniment = s.accompaniment, fromOnset = fromOnset,
            transposition = s.transposition,
        )
    }

    private fun begin(plan: PlayPlan, compensate: Boolean = false, entry: BeatEntry? = null, switchAtMs: Long? = null) {
        pending = null
        val s = _settings.value
        player.play(plan, s.notes, compensate, s.metronome, entry, switchAtMs) { _state.value = ScorePlayer.State.STOPPED }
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
