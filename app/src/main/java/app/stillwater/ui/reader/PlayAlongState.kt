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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.stillwater.score.PlayStep
import app.stillwater.score.ScorePlayer
import app.stillwater.score.Tracking

/** Ask the pages to show line [y] of [page]; [jump] when the person chose where to start. [id] makes each new. */
internal data class FollowRequest(val page: Int, val y: Float, val jump: Boolean, val id: Int)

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
    val choosePosition: (measure: Int, onset: Double) -> Unit,
) {
    val choose: (Int) -> Unit = { choosePosition(it, 0.0) }

    /** What pages draw; taps choose measures only when [taps] (the play bar is out and nothing is being drawn). */
    fun overlay(taps: Boolean) = PageOverlay(marker, if (!taps) null else { page, fx, fy ->
        pageTracking.value?.positionAt(page, fx, fy)?.let { (m, onset) -> choosePosition(m, onset); true } ?: false
    })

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

/** A play-along session for [linked] (none for null), stopped when it's left or the app goes to the background. */
@Composable
internal fun rememberPlayAlong(linked: LinkedScore?, prefs: PlayAlongPrefs): PlayAlongView? {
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
    // Every frame while playing, so the cursor glides with the beat.
    val jumps by session.jumps.collectAsStateWithLifecycle()
    LaunchedEffect(session, state, jumps) {
        position.value = session.position()
        step.value = session.step()
        while (state == ScorePlayer.State.PLAYING) {
            position.value = session.position()
            step.value = session.step()
            withFrameNanos { }
        }
    }
    val settings by session.settings.collectAsStateWithLifecycle()
    val voice = settings.voice
    val pa = remember(linked, voice) {
        val (part, staff) = session.trackingStaff(voice)
        linked.playAlong?.forStaff(part, staff, session.tracksReferenceNotes(voice))
    }
    val currentTracking = rememberUpdatedState(pa)
    var previousMeasure by remember(session) { mutableStateOf<Int?>(null) }
    // Turn pages when the music reaches another line ([PlayAlongFollow] decides whether that needs a turn).
    LaunchedEffect(session, pa) {
        snapshotFlow { position.value?.first }.collect { m ->
            if (m == null || pa == null || !pa.available) { previousMeasure = null; return@collect }
            val page = pa.pageOf(m) ?: return@collect
            val y = pa.lineY(m) ?: 0f
            val last = follow.value
            // The music going back (a repeat, D.S. or a loop) is a jump back; going on is a forward turn only.
            val back = previousMeasure != null && m < previousMeasure!!
            previousMeasure = m
            if (last == null || last.page != page || last.y != y) follow.value = FollowRequest(page, y, jump = back, id = ++requests.intValue)
        }
    }
    val marker = remember(session) {
        derivedStateOf {
            val p = currentTracking.value ?: return@derivedStateOf null
            (position.value ?: chosen.value.takeIf { state == ScorePlayer.State.STOPPED })?.let { (m, into) -> p.marker(m, into, tracking) }
        }
    }
    return remember(session, prefs) {
        PlayAlongView(session, prefs, position, step, marker, follow, chosen, currentTracking) { m, onset ->
            session.select(m, onset)?.let { selected ->
                chosen.value = selected
                position.value = session.position()
                step.value = session.step() ?: PlayStep(0, selected.first, selected.second)
                val activeMap = currentTracking.value?.takeIf { it.available }
                val page = activeMap?.pageOf(selected.first)
                if (page != null) follow.value = FollowRequest(page, activeMap.lineY(selected.first) ?: 0f, jump = true, id = ++requests.intValue)
            }
        }
    }
}
