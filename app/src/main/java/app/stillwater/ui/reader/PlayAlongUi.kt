package app.stillwater.ui.reader

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberUpdatedState
import app.stillwater.score.LoopEdit
import app.stillwater.score.LoopRange
import app.stillwater.ui.score.LoopControls
import app.stillwater.ui.score.PracticeVoiceOptions
import app.stillwater.ui.score.TranspositionDialog
import app.stillwater.ui.score.transpositionLabel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.stillwater.ui.score.MetronomeChip
import app.stillwater.ui.score.TempoControl
import app.stillwater.ui.score.WaitingForBeat
import kotlinx.coroutines.delay
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.score.PageMarker
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.PlayBar
import app.stillwater.score.ScorePlayer
import app.stillwater.score.TrackingMode
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which view a score with a linked MusicXML shows: the original page (default), the rendered MusicXML, or its MIDI
 * (#102), which is never remembered: a score doesn't open on it.
 */
enum class ScoreView(val label: String) { ORIGINAL("Page"), MUSICXML("MusicXML"), MIDI("MIDI") }

/** Chooses between a score's [views]. */
@Composable
internal fun ScoreViewChooser(view: ScoreView, onView: (ScoreView) -> Unit, modifier: Modifier = Modifier, views: List<ScoreView> = ScoreView.entries, enabled: Boolean = true) {
    SingleChoiceSegmentedButtonRow(modifier.semantics { contentDescription = "View" }) {
        views.forEachIndexed { i, v ->
            SegmentedButton(
                selected = view == v, onClick = { if (v != view) onView(v) }, enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(i, views.size), icon = {},
            ) { Text(v.label, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/**
 * Play-along preferences, remembered on this device (#75): the tracking mode for all scores (a subtle cursor by
 * default, highlighting opt-in), and per score its view and whether the play bar is shown.
 */
class PlayAlongPrefs(context: Context, private val fileKey: String) {
    private val prefs = context.getSharedPreferences("play_along", Context.MODE_PRIVATE)
    private val _tracking = MutableStateFlow(
        runCatching { TrackingMode.valueOf(prefs.getString("tracking", "")!!) }.getOrDefault(TrackingMode.CURSOR),
    )
    private val _view = MutableStateFlow(
        runCatching { ScoreView.valueOf(prefs.getString("view:$fileKey", "")!!) }.getOrNull()?.takeIf { it != ScoreView.MIDI } ?: ScoreView.ORIGINAL,
    )
    private val _barShown = MutableStateFlow(prefs.getBoolean("bar:$fileKey", true))
    val tracking: StateFlow<TrackingMode> = _tracking.asStateFlow()
    val view: StateFlow<ScoreView> = _view.asStateFlow()
    val barShown: StateFlow<Boolean> = _barShown.asStateFlow()

    private val _turnPages = MutableStateFlow(prefs.getBoolean("turnPages", true))
    private val _turnLead = MutableStateFlow(prefs.getInt("turnLead", 0).coerceIn(TurnAhead.LEADS))
    /** Whether pages turn with the music, and how many bars before it gets there (#60), for all scores. */
    val turnPages: StateFlow<Boolean> = _turnPages.asStateFlow()
    val turnLead: StateFlow<Int> = _turnLead.asStateFlow()

    fun setTurnPages(on: Boolean) { prefs.edit().putBoolean("turnPages", on).apply(); _turnPages.value = on }
    fun setTurnLead(bars: Int) {
        val lead = bars.coerceIn(TurnAhead.LEADS)
        prefs.edit().putInt("turnLead", lead).apply()
        _turnLead.value = lead
    }

    fun setTracking(mode: TrackingMode) { prefs.edit().putString("tracking", mode.name).apply(); _tracking.value = mode }
    fun setView(view: ScoreView) { if (view == ScoreView.MIDI) return; prefs.edit().putString("view:$fileKey", view.name).apply(); _view.value = view }
    fun setBarShown(shown: Boolean) { prefs.edit().putBoolean("bar:$fileKey", shown).apply(); _barShown.value = shown }
}

/** What a page draws over itself while playing along: the marker (read while drawing) and taps on measures. */
internal class PageOverlay(
    val marker: State<PageMarker?>,
    /** A tap at ([fx], [fy]) of page [page]; true when it chose a measure (then it doesn't turn the page). */
    val onTap: ((page: Int, fx: Float, fy: Float) -> Boolean)?,
    /** The bar at whose start the page will turn early (#60). */
    val turn: State<PageMarker?>? = null,
)

/** The marker for [page], drawn over it in page fractions (the same space ink uses), and measure taps. */
@Composable
internal fun PageOverlayLayer(overlay: PageOverlay, page: Int) {
    val accent = Sw.Accent
    val tap = overlay.onTap
    Canvas(
        Modifier.fillMaxSize().then(
            if (tap == null) Modifier else Modifier.pointerInput(page) {
                // Only a tap that chooses a measure is used; anything else goes on to the page (turns, zoom).
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                    if (tap(page, up.position.x / size.width, up.position.y / size.height)) up.consume()
                }
            },
        ),
    ) {
        overlay.turn?.value?.takeIf { it.page == page }?.let { t ->
            val top = Offset(t.points[0].x * size.width, t.points[0].y * size.height)
            val bottom = Offset(t.points[3].x * size.width, t.points[3].y * size.height)
            drawLine(accent, top, bottom, 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
            drawPath(turnFlag(top, 10.dp.toPx()), accent)
        }
        val m = overlay.marker.value?.takeIf { it.page == page } ?: return@Canvas
        val pts = m.points.map { Offset(it.x * size.width, it.y * size.height) }
        when (m.kind) {
            PageMarker.Kind.CURSOR -> drawLine(accent.copy(alpha = 0.85f), pts[0], pts[1], strokeWidth = 2.dp.toPx())
            else -> {
                val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                val alpha = if (m.kind == PageMarker.Kind.NOTE) 0.3f else 0.14f
                drawPath(path, accent.copy(alpha = alpha))
                drawPath(path, accent.copy(alpha = 0.6f), style = Stroke(width = 1.dp.toPx()))
            }
        }
    }
}

/**
 * The measure play bar (#75): play/pause, stop, tempo, metronome and count-in, the tracking, and every
 * measure of the piece in order, with page and line breaks marked. Tap or drag along the measures to choose the
 * start (dragging while playing moves playback there). The playing position follows the music.
 */
@Composable
internal fun PlayAlongBar(
    session: PlayAlongSession,
    position: State<Pair<Int, Double>?>,
    tracking: TrackingMode, onTracking: (TrackingMode) -> Unit,
    onChoose: (measure: Int) -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit,
    notice: String?,
    /** The pages being turned with the music (#60); null where there are none to turn. */
    turns: PlayAlongView? = null,
    /** Whether the pages are what is shown: only they turn. */
    onPages: Boolean = true,
) {
    val state by session.state.collectAsStateWithLifecycle()
    val start by session.start.collectAsStateWithLifecycle()
    val settings by session.settings.collectAsStateWithLifecycle()
    val loop by session.loop.collectAsStateWithLifecycle()
    val idle = state == ScorePlayer.State.STOPPED
    var options by remember { mutableStateOf(false) }
    var turnsOpen by remember { mutableStateOf(false) }
    var transposeOpen by remember { mutableStateOf(false) }
    var tempoNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tempoNote) { if (tempoNote != null) { delay(5000); tempoNote = null } }
    val accent by remember(session) { session.metronome?.accent ?: MutableStateFlow(true) }.collectAsStateWithLifecycle()
    val cells = remember(session) { PlayBar.cells(session.measureCount, session.linked.playAlong) }
    val lengths = remember(session) { session.linked.score.measureTimes().map { it.wholes } }
    Column(Modifier.fillMaxWidth().background(Sw.Sidebar).padding(horizontal = 4.dp, vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Scrolls on a narrow screen, so the options and Hide are always in reach.
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPlayPause) {
                    val playing = state == ScorePlayer.State.PLAYING
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play from bar ${start + 1}")
                }
                if (!idle) IconButton(onClick = session::stop) { Icon(Icons.Rounded.Stop, "Stop") }
                TempoControl(session) { tempoNote = it }
                MetronomeChip(session, Modifier.padding(horizontal = 4.dp))
                FilterChip(
                    loop != null, { session.setLoop(if (loop == null) LoopEdit.around(start, session.measureCount) else null) },
                    { Text("Loop") }, Modifier.padding(end = 4.dp),
                )
                WaitingForBeat(session, Modifier.padding(horizontal = 4.dp))
            }
            Box {
                IconButton(onClick = { options = true }) { Icon(Icons.Rounded.Tune, "Play-along options") }
                DropdownMenu(expanded = options, onDismissRequest = { options = false }) {
                    DropdownMenuItem(
                        text = { Text("Count-in bar") }, enabled = idle,
                        trailingIcon = { if (settings.countIn) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                        onClick = { session.updateSettings { it.copy(countIn = !it.countIn) } },
                    )
                    session.metronome?.let { m ->
                        DropdownMenuItem(
                            text = { Text("Accent beat 1") },
                            trailingIcon = { if (accent) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                            onClick = { m.setAccent(!accent) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Play the notes") },
                        trailingIcon = { if (settings.notes) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                        onClick = { session.updateSettings { it.copy(notes = !it.notes) } },
                    )
                    DropdownMenuItem(
                        text = { Text("Count-in each loop") }, enabled = loop != null,
                        trailingIcon = { if (settings.loopCountIn) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                        onClick = { session.updateSettings { it.copy(loopCountIn = !it.loopCountIn) } },
                    )
                    if (session.hasJumps) DropdownMenuItem(
                        text = { Text("Follow repeats") }, enabled = idle,
                        trailingIcon = { if (settings.repeats) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                        onClick = { session.updateSettings { it.copy(repeats = !it.repeats) } },
                    )
                    if (session.hasRestBars) DropdownMenuItem(
                        text = { Text("Skip rests") }, enabled = idle,
                        trailingIcon = { if (settings.skipRests) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent) },
                        onClick = { session.updateSettings { it.copy(skipRests = !it.skipRests) } },
                    )
                    DropdownMenuItem(
                        text = { Text(transpositionLabel(session.soundingOffset(settings), settings.transposition)) },
                        onClick = { options = false; transposeOpen = true },
                    )
                    if (session.voices.size > 1) {
                        HorizontalDivider()
                        PracticeVoiceOptions(session, settings, idle, onSelected = { options = false })
                    }
                    HorizontalDivider()
                    if (turns != null) DropdownMenuItem(
                        text = { Text("Automatic page turns\u2026") },
                        onClick = { options = false; turnsOpen = true },
                    )
                    listOf(TrackingMode.OFF to "Tracking off", TrackingMode.CURSOR to "Cursor", TrackingMode.HIGHLIGHT to "Note highlight").forEach { (mode, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            trailingIcon = { if (tracking == mode) Icon(Icons.Rounded.Check, "Selected", tint = Sw.Accent) },
                            onClick = { options = false; onTracking(mode) },
                        )
                    }
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Hide the play bar") }
        }
        MeasureStrip(
            cells.size, cells.map { it.newPage }, cells.map { it.newLine }, start, loop, position, lengths,
            Modifier.fillMaxWidth().padding(horizontal = 8.dp), onChoose, onLoop = { session.setLoop(it) },
            turnAt = turns?.autoTurn?.upcoming?.takeIf { it.early > 0 }?.atBar,
        )
        loop?.let { LoopControls(it, session.measureCount, session::setLoop, Modifier.horizontalScroll(rememberScrollState())) }
        if (turns != null && onPages) PageTurnRow(turns)
        if (turns != null && turnsOpen) PageTurnDialog(turns.prefs) { turnsOpen = false }
        if (transposeOpen) TranspositionDialog(session) { transposeOpen = false }
        session.soundingOffset(settings).takeIf { it != 0 }?.let { Text(app.stillwater.score.soundingLabel(it), color = Sw.Accent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp)) }
        tempoNote?.let { Text(it, color = Sw.Warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
        if (session.voices.size > 1) {
            val activeStaff = session.defaultGroupLabel?.takeIf { settings.voice == null }
                ?: session.voiceChoice(settings.voice)?.label
            activeStaff?.let { Text(it, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp)) }
        }
        notice?.let { Text(it, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
    }
}

/** Every measure as an equal slice; numbers where they fit, ticks at line breaks and taller ones at page breaks. */
@Composable
private fun MeasureStrip(
    count: Int, newPage: List<Boolean>, newLine: List<Boolean>, start: Int, loop: LoopRange?, position: State<Pair<Int, Double>?>,
    lengths: List<Double>, modifier: Modifier, onChoose: (Int) -> Unit, onLoop: (LoopRange) -> Unit,
    turnAt: Int? = null,
) {
    val looping by rememberUpdatedState(loop != null)
    val measurer = rememberTextMeasurer()
    val text = Sw.Text
    val dim = Sw.TextDim
    val accent = Sw.Accent
    val style = TextStyle(fontSize = 10.sp, color = dim)
    Box(modifier.height(40.dp)) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics {
                    contentDescription = if (loop != null) "Measures: looping bars ${loop.first + 1} to ${loop.last + 1} of $count. Tap to choose where to start, drag to set the loop."
                    else "Measures: bar ${start + 1} of $count chosen to start. Tap or drag to choose."
                }
                .pointerInput(count) { detectTapGestures { onChoose(PlayBar.measureAt(it.x / size.width, count)) } }
                .pointerInput(count) {
                    var first = -1
                    var last = -1
                    // Dragging chooses the start; with a loop on, it sets the loop's bars from where it began to where it ends.
                    detectHorizontalDragGestures(
                        onDragStart = { first = PlayBar.measureAt(it.x / size.width, count); last = first },
                        onDragEnd = {
                            if (last >= 0) { if (looping) onLoop(LoopEdit.dragged(first, last, count)) else onChoose(last) }
                            first = -1; last = -1
                        },
                    ) { change, _ ->
                        change.consume()
                        last = PlayBar.measureAt(change.position.x / size.width, count)
                    }
                },
        ) {
            if (count <= 0) return@Canvas
            val w = size.width
            val slice = w / count
            val mid = size.height * 0.62f
            drawLine(dim.copy(alpha = 0.5f), Offset(0f, mid), Offset(w, mid), strokeWidth = 2.dp.toPx())
            loop?.let {
                val l = it.first * slice
                drawRect(accent.copy(alpha = 0.12f), topLeft = Offset(l, mid - 14.dp.toPx()), size = androidx.compose.ui.geometry.Size(((it.last + 1) * slice - l).coerceAtLeast(3.dp.toPx()), 28.dp.toPx()))
                drawLine(accent, Offset(l, mid - 14.dp.toPx()), Offset(l, mid + 14.dp.toPx()), strokeWidth = 2.dp.toPx())
                drawLine(accent, Offset((it.last + 1) * slice, mid - 14.dp.toPx()), Offset((it.last + 1) * slice, mid + 14.dp.toPx()), strokeWidth = 2.dp.toPx())
            }
            // The chosen start.
            drawRect(accent.copy(alpha = 0.25f), topLeft = Offset(start * slice, mid - 9.dp.toPx()), size = androidx.compose.ui.geometry.Size(slice.coerceAtLeast(3.dp.toPx()), 18.dp.toPx()))
            for (i in 0 until count) {
                val x = i * slice
                when {
                    newPage[i] -> drawLine(text, Offset(x, mid - 10.dp.toPx()), Offset(x, mid + 10.dp.toPx()), strokeWidth = 2.dp.toPx())
                    newLine[i] -> drawLine(dim, Offset(x, mid - 6.dp.toPx()), Offset(x, mid + 6.dp.toPx()), strokeWidth = 1.dp.toPx())
                }
            }
            val every = PlayBar.labelEvery(count, w, 22.dp.toPx())
            for (i in 0 until count step every) {
                val label = measurer.measure("${i + 1}", style)
                drawText(label, topLeft = Offset((i + 0.5f) * slice - label.size.width / 2f, 0f))
            }
            turnAt?.let {
                val top = Offset(it * slice, mid - 12.dp.toPx())
                drawLine(accent, top, Offset(it * slice, mid + 8.dp.toPx()), strokeWidth = 2.dp.toPx())
                drawPath(turnFlag(top, 8.dp.toPx()), accent)
            }
            position.value?.let { (m, into) ->
                val x = PlayBar.fractionOf(m, into, lengths.getOrElse(m) { 1.0 }, count) * w
                drawCircle(accent, radius = 5.dp.toPx(), center = Offset(x, mid))
            }
        }
    }
}
