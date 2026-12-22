package app.stillwater.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.score.rememberMetronome
import app.stillwater.score.LinkedScore
import app.stillwater.score.PageMarker
import app.stillwater.score.PlayAlong
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.PracticeSettings
import app.stillwater.ui.appContainer
import app.stillwater.ui.midi.MidiFollower
import app.stillwater.ui.midi.ScoreMidiView
import app.stillwater.ui.midi.rememberScoreMidi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import app.stillwater.score.PlayStep
import app.stillwater.score.PlayedBars
import app.stillwater.score.ScorePlayer
import app.stillwater.score.Tracking

/** Ask the pages to show line [y] of [page]; [jump] when the person chose where to start. [id] makes each new. */
internal data class FollowRequest(
    val page: Int, val y: Float, val jump: Boolean, val id: Int,
    /** The music reached a new bar: the bars being played, and the one before. Null when a start was chosen. */
    val order: PlayedBars? = null, val from: Int? = null,
)

/** Everything a viewer needs to play along with [session] over its pages (#75). */
internal class PlayAlongView(
    val session: PlayAlongSession,
    val prefs: PlayAlongPrefs,
    val position: State<Pair<Int, Double>?>,
    val step: State<PlayStep?>,
    val marker: State<PageMarker?>,
    val follow: State<FollowRequest?>,
    val chosen: State<Pair<Int, Double>?>,
    private val pageTracking: State<PlayAlong?>,
    /** Set while the score's MIDI plays in place of the practice playback (#102); it then says where the music is. */
    private val midi: State<MidiFollower?>,
    val autoTurn: AutoTurn,
    val choosePosition: (measure: Int, onset: Double) -> Unit,
    private val goTo: (measure: Int) -> Unit,
) {
    /** What the rendered MusicXML highlights: the music's place, else the chosen start. Null: nothing for certain. */
    fun highlighted(start: Int): Pair<Int, Double>? =
        step.value?.let { it.measure to it.onset } ?: if (midi.value != null) null else chosen.value ?: (start to 0.0)

    val choose: (Int) -> Unit = { choosePosition(it, 0.0) }

    /** What pages draw; taps choose measures only when [taps] (the play bar is out and nothing is being drawn). */
    fun overlay(taps: Boolean) = PageOverlay(marker, if (!taps) null else { page, fx, fy ->
        pageTracking.value?.positionAt(page, fx, fy)?.let { (m, onset) -> choosePosition(m, onset); true } ?: false
    }, turnMark)

    /** The start of the bar where the page will turn early, where the map knows it (#60). */
    private val turnMark = derivedStateOf {
        autoTurn.upcoming?.takeIf { it.early > 0 }
            ?.let { pageTracking.value?.measureMarker(it.atBar) }?.takeIf { it.kind == PageMarker.Kind.MEASURE }
    }

    /** Follows the music again after a turn by hand, going to where it is now. */
    fun resumeTurns() {
        autoTurn.follow()
        position.value?.let { (m, _) -> goTo(m) }
    }

    /** Where the practice playback is, or would start. */
    fun place(): Pair<Int, Double> = session.position() ?: chosen.value ?: (session.start.value to 0.0)

    /** What to tell the person about following this score, if anything. */
    fun notice(): String? = playAlongNotice(session.linked)
}

/** What to tell the person about how closely [linked] can be followed on its pages; null when note by note throughout. */
internal fun playAlongNotice(linked: LinkedScore): String? {
    val pa = linked.playAlong
        ?: return "This MusicXML has no map of the pages, so playback isn't followed on them. Convert the pages again to follow it."
    if (!pa.available) return pa.reason
    val s = pa.summary()
    val note = s[Tracking.NOTE] ?: 0
    if (note == pa.measureCount) return null
    val measure = s[Tracking.MEASURE] ?: 0
    val line = s[Tracking.LINE] ?: 0
    val none = s[Tracking.NONE] ?: 0
    val parts = listOfNotNull(
        "note by note in $note".takeIf { note > 0 },
        "by the bar in $measure".takeIf { measure > 0 },
        "by the line in $line".takeIf { line > 0 },
    )
    val followed = when {
        parts.isEmpty() -> "Playback isn't followed on the pages"
        parts.size == 1 && none == 0 -> "Followed ${parts.single().substringBefore(" in ")} throughout"
        else -> "Followed " + parts.joinToString(", ") + " of ${pa.measureCount} bars"
    }
    return followed + (if (none > 0 && parts.isNotEmpty()) "; $none bars aren't on a line that was found." else ".") +
        (if (line > 0 || measure > 0) " Where a note is uncertain, its bar or line is marked instead." else "")
}

/** A score's three views and their one playhead (#102): what is shown, and which of the two players is in use. */
internal class ScoreViews(
    val view: ScoreView,
    /** The play-along, following the MIDI while [midi] is set. */
    val playAlong: PlayAlongView?,
    /** The MIDI and its transport while in use: as the view, or still playing behind another one. */
    val midi: ScoreMidiView?,
    val choose: (ScoreView) -> Unit,
    /** Goes back to the practice playback, at the place the MIDI had reached. */
    val closeMidi: () -> Unit,
)

/**
 * [linked]'s views. Choosing MIDI hands it the place in the score, and it plays in place of the practice playback;
 * another view follows it for as long as it plays. Once it isn't playing, leaving it hands the place back.
 */
@Composable
internal fun rememberScoreViews(linked: LinkedScore?, prefs: PlayAlongPrefs, onMessage: (String) -> Unit): ScoreViews {
    val remembered by prefs.view.collectAsStateWithLifecycle()
    var midiShown by rememberSaveable(linked?.musicXmlId) { mutableStateOf(false) }
    var midiOpen by rememberSaveable(linked?.musicXmlId) { mutableStateOf(false) }
    val startAt = remember(linked) { mutableStateOf<Pair<Int, Double>?>(null) }
    val midi = rememberScoreMidi(linked?.musicXmlId, linked?.score, midiOpen, { startAt.value }, onMessage)
    val playAlong = rememberPlayAlong(linked, prefs, midi?.follower)
    var handBack by remember(linked) { mutableStateOf<Pair<Int, Double>?>(null) }
    // Once the MIDI is closed, so the choice goes to the practice playback.
    LaunchedEffect(midiOpen, handBack) {
        val place = handBack ?: return@LaunchedEffect
        if (!midiOpen) { playAlong?.choosePosition(place.first, place.second); handBack = null }
    }
    fun close() {
        handBack = midi?.follower?.leavingAt()
        midiOpen = false
        midiShown = false
    }
    return ScoreViews(
        if (midiShown && linked != null) ScoreView.MIDI else remembered, playAlong, midi,
        choose = { v ->
            if (v == ScoreView.MIDI) {
                if (!midiOpen) {
                    startAt.value = playAlong?.place()
                    playAlong?.session?.silence()
                    midiOpen = true
                }
                midiShown = true
            } else {
                prefs.setView(v)
                if (midi?.playing == true) midiShown = false else close()
            }
        },
        closeMidi = ::close,
    )
}

/**
 * A play-along session for [linked] (none for null), stopped when it's left or the app goes to the background. With
 * [midi] the views follow the score's MIDI instead (#102), and a tap moves that; the session keeps still.
 */
@Composable
internal fun rememberPlayAlong(linked: LinkedScore?, prefs: PlayAlongPrefs, midi: MidiFollower? = null): PlayAlongView? {
    if (linked == null) return null
    val playerPrefs = appContainer().playerPrefs
    // The metronome outlives a session (#87), so it keeps going while the pages and views change.
    val metronome = rememberMetronome()
    val session = remember(linked) {
        PlayAlongSession(
            ScorePlayer(metronome.output), linked, PracticeSettings.forScore(linked.score, playerPrefs.value.value.skipRestBars),
            metronome = metronome,
        )
    }
    // Skip rests is remembered across scores (#80), as on the score screen.
    LaunchedEffect(session) {
        session.settings.map { it.skipRests }.distinctUntilChanged().collect { on ->
            if (on != playerPrefs.value.value.skipRestBars) playerPrefs.update { it.copy(skipRestBars = on) }
        }
    }
    app.stillwater.ui.score.PersistTransposition(session, linked.musicXmlId)
    DisposableEffect(session) { onDispose { session.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.silence() }
    val state by session.state.collectAsStateWithLifecycle()
    val tracking by prefs.tracking.collectAsStateWithLifecycle()
    val position = remember(session) { mutableStateOf<Pair<Int, Double>?>(null) }
    val step = remember(session) { mutableStateOf<PlayStep?>(null) }
    val chosen = remember(session) { mutableStateOf<Pair<Int, Double>?>(null) }
    val follow = remember(session) { mutableStateOf<FollowRequest?>(null) }
    val requests = remember(session) { mutableIntStateOf(0) }
    val settings by session.settings.collectAsStateWithLifecycle()
    val voice = settings.voice
    val pa = remember(linked, voice) {
        val (part, staff) = session.trackingStaff(voice)
        linked.playAlong?.forStaff(part, staff, session.tracksReferenceNotes(voice))
    }
    // Every frame while playing, so the cursor glides with the beat.
    val jumps by session.jumps.collectAsStateWithLifecycle()
    val currentTracking = rememberUpdatedState<PlayAlong?>(pa)
    val autoTurn = remember(session, prefs) {
        AutoTurn(prefs) { m -> currentTracking.value?.takeIf { it.available }?.let { p -> p.pageOf(m)?.let { BarPlace(it, p.lineY(m)) } } }
    }
    // Pressing Play or choosing a start goes back to following, whatever was turned to before.
    LaunchedEffect(autoTurn, state, jumps) { if (state == ScorePlayer.State.PLAYING) autoTurn.follow() }
    val follower = rememberUpdatedState(midi)
    val midiState = midi?.playback?.player?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(autoTurn, midiState, midi?.playback?.moves) { if (midi?.playing == true) autoTurn.follow() }
    LaunchedEffect(session, state, jumps, midi, midiState, midi?.playback?.moves) {
        if (midi != null) {
            do {
                position.value = midi.position()
                step.value = position.value?.let { (m, into) -> session.stepAt(m, into) }
                autoTurn.order = if (midi.playing) midi.bars() else null
                if (midi.playing) withFrameNanos { }
            } while (midi.playing)
            autoTurn.order = null
            return@LaunchedEffect
        }
        position.value = session.position()
        autoTurn.order = if (state == ScorePlayer.State.PLAYING) session.bars() else null
        step.value = session.step()
        while (state == ScorePlayer.State.PLAYING) {
            position.value = session.position()
            step.value = session.step()
            autoTurn.order = session.bars()
            withFrameNanos { }
        }
    }
    var previousMeasure by remember(session) { mutableStateOf<Int?>(null) }
    // Each new bar asks the pages whether it needs a turn ([AutoTurn] decides).
    LaunchedEffect(session, pa, autoTurn) {
        snapshotFlow { autoTurn.order }.collect { order ->
            val m = order?.let { it.bars[it.at] }
            if (order == null || m == null || pa == null || !pa.available) { previousMeasure = null; return@collect }
            val from = previousMeasure
            previousMeasure = m
            val page = pa.pageOf(m) ?: return@collect
            // The music going back (a repeat, D.S. or a loop) is a jump back; going on is a forward turn only.
            val back = from != null && m < from
            follow.value = FollowRequest(page, pa.lineY(m) ?: 0f, jump = back, id = ++requests.intValue, order = order, from = from)
        }
    }
    val marker = remember(session) {
        derivedStateOf {
            val p = currentTracking.value ?: return@derivedStateOf null
            (position.value ?: chosen.value.takeIf { state == ScorePlayer.State.STOPPED && follower.value == null })?.let { (m, into) -> p.marker(m, into, tracking) }
        }
    }
    fun goTo(measure: Int) {
        val map = currentTracking.value?.takeIf { it.available } ?: return
        val page = map.pageOf(measure) ?: return
        follow.value = FollowRequest(page, map.lineY(measure) ?: 0f, jump = true, id = ++requests.intValue)
    }
    // Moving the MIDI while it is paused shows the place it was moved to; laying it out isn't a move.
    LaunchedEffect(midi) {
        val playback = midi?.playback ?: return@LaunchedEffect
        snapshotFlow { playback.piece }.first { it != null }
        snapshotFlow { playback.moves }.drop(1).collect { if (!midi.playing) midi.position()?.let { (m, _) -> goTo(m) } }
    }
    return remember(session, prefs) {
        PlayAlongView(session, prefs, position, step, marker, follow, chosen, currentTracking, follower, autoTurn, { m, onset ->
            val playing = follower.value
            if (playing != null) {
                // As with the practice playback, a tap while the music plays doesn't move it.
                if (!playing.playing) playing.goTo(m, onset)
            } else session.select(m, onset)?.let { selected ->
                chosen.value = selected
                position.value = session.position()
                step.value = session.step() ?: PlayStep(0, selected.first, selected.second)
                goTo(selected.first)
            }
        }, ::goTo)
    }
}
