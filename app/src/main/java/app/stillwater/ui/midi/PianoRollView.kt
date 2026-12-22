package app.stillwater.ui.midi

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiSummary
import app.stillwater.synth.PerformancePlayer
import app.stillwater.ui.theme.LocalSwPalette
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.floor

private val KEYS = 44.dp
private val RULER = 24.dp
private val BLACK_KEYS = setOf(1, 3, 6, 8, 10)

/** What the roll shows of [roll], and the note picked in it. */
@Stable
internal class PianoRollState(val roll: PianoRoll, private val density: Density) {
    /** Null until the roll has been measured. */
    var view by mutableStateOf<RollView?>(null)
        private set
    /** How far the keys are scrolled up from the highest. */
    var top by mutableFloatStateOf(0f)
        private set
    var rowPx by mutableFloatStateOf(1f)
        private set
    var selected by mutableStateOf<Int?>(null)
    /** Off once the person looks around while it plays, until they ask to follow again. */
    var following by mutableStateOf(true)

    // A little room above and below, and never less than an octave.
    val highest = maxOf(roll.highestKey + 2, roll.lowestKey + 10).coerceAtMost(127)
    val lowest = minOf(roll.lowestKey - 2, highest - 12).coerceAtLeast(0)
    private val rows = highest - lowest + 1
    private var height = 0f

    val rulerPx = with(density) { RULER.toPx() }
    val keysPx = with(density) { KEYS.toPx() }

    /** Fits the roll to [size]; the first time, it shows [playhead]. */
    fun measured(size: IntSize, playhead: Long) {
        val width = (size.width - keysPx).coerceAtLeast(1f)
        height = (size.height - rulerPx).coerceAtLeast(1f)
        with(density) { rowPx = (height / rows).coerceIn(10.dp.toPx(), 22.dp.toPx()) }
        view = view?.resized(width) ?: with(density) {
            // Out to the whole piece, or two minutes of a long one: more would only be a smear, and slow to draw.
            val min = width / (roll.durationMicros / 1e6f).coerceIn(1f, 120f)
            RollView(width, roll.durationMicros, minPxPerSecond = min, maxPxPerSecond = maxOf(800.dp.toPx(), min), pxPerSecond = maxOf(80.dp.toPx(), min)).showing(playhead)
        }
        scrollKeys(0f)
    }

    fun scrollTime(px: Float): Float = change { it.scrolledBy(px) }
    fun zoom(factor: Float, x: Float) { change { it.zoomedBy(factor, x) } }
    fun show(micros: Long) { change { it.showing(micros) } }

    /** Returns how far the notes moved, in pixels. */
    private inline fun change(by: (RollView) -> RollView): Float {
        val before = view ?: return 0f
        val after = by(before)
        view = after
        return ((after.startMicros - before.startMicros) * after.pxPerSecond / 1e6).toFloat()
    }

    fun scrollKeys(px: Float): Float {
        val before = top
        top = (top + px).coerceIn(0f, (rows * rowPx - height).coerceAtLeast(0f))
        return top - before
    }

    /** The top of [key]'s row, below the ruler. */
    fun yOf(key: Int): Float = rulerPx + (highest - key) * rowPx - top
    fun keyAt(y: Float): Int = highest - floor((y - rulerPx + top) / rowPx).toInt()

    fun select(note: Int) {
        selected = note
        show(roll.notes[note].startMicros)
        val y = yOf(roll.notes[note].key) - rulerPx
        if (y < 0) scrollKeys(y) else if (y + rowPx > height) scrollKeys(y + rowPx - height)
    }
}

/**
 * The notes of a MIDI file against time (#100), with [playback]'s place in them. Drag to look around and pinch to
 * zoom; tap a note to pick it, or anywhere else to move there.
 */
@Composable
internal fun PianoRollView(file: MidiFile, summary: MidiSummary, playback: MidiPlayback, tracks: ShownTracks) {
    val density = LocalDensity.current
    val pattern = playback.pattern
    val state by produceState<PianoRollState?>(null, file, pattern, density) {
        value = null
        value = PianoRollState(withContext(Dispatchers.Default) { PianoRoll.of(file, pattern) }, density)
    }
    val names = remember(summary) { rollTrackNames(summary) }
    val hidden = tracks.hidden
    val s = state
    if (s == null) return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    LaunchedEffect(s, hidden) { if (s.selected?.let { s.roll.notes[it].track } in hidden) s.selected = null }

    val playing = playback.player.state.collectAsStateWithLifecycle().value == PerformancePlayer.State.PLAYING
    // Read only where it is drawn or announced, so that playing doesn't recompose the roll.
    val position = remember(s) { mutableLongStateOf(playback.player.positionMicros()) }
    LaunchedEffect(s, playback, playing, playback.piece, playback.moves) {
        s.following = true
        while (true) {
            position.longValue = playback.player.positionMicros()
            if (s.following) s.show(position.longValue)
            if (!playing) break
            withInfiniteAnimationFrameNanos { }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Notes(s, playback, hidden, playing, { position.longValue }, Modifier.weight(1f))
        Tools(s, playback, names, hidden, playing) { position.longValue }
    }
}

@Composable
private fun Notes(
    s: PianoRollState, playback: MidiPlayback, hidden: Set<Int>, playing: Boolean, position: () -> Long, modifier: Modifier,
) {
    val palette = LocalSwPalette.current
    val colors = remember(palette, s) {
        val last = s.roll.notes.maxOfOrNull { it.track } ?: 0
        List(last + 1) { trackColor(palette, it) }
    }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val label = MaterialTheme.typography.labelSmall.copy(color = Sw.TextDim)
    val content = Sw.Content
    val line = Sw.Hairline
    val blackRow = Sw.Sidebar
    val side = Sw.Sidebar
    val picked = Sw.Text
    val playhead = Sw.Accent
    val bars = playback.bars
    val seconds by remember(s) { derivedStateOf { position() / 1_000_000 } }

    val lookAround = { if (playing) s.following = false }
    val time = rememberScrollableState { d -> lookAround(); -s.scrollTime(-d) }
    val keys = rememberScrollableState { d -> -s.scrollKeys(-d) }
    Box(
        modifier.fillMaxWidth().clipToBounds().onSizeChanged { s.measured(it, position()) }.testTag("pianoRoll")
            .semantics {
                contentDescription = "Piano roll, %,d %s from %s to %s".format(
                    Locale.ROOT, s.roll.notes.size, if (s.roll.notes.size == 1) "note" else "notes",
                    noteName(s.roll.lowestKey), noteName(s.roll.highestKey),
                )
                stateDescription = "At ${clock(seconds * 1_000_000)} of ${clock(s.roll.durationMicros)}"
            }
            // Two fingers zoom time; seen before the scrolling below, which would take them as a drag.
            .pointerInput(s) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            lookAround()
                            val pan = event.calculatePan()
                            s.zoom(event.calculateZoom(), event.calculateCentroid(useCurrent = false).x - s.keysPx)
                            s.scrollTime(-pan.x)
                            s.scrollKeys(-pan.y)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .scrollable(time, Orientation.Horizontal)
            .scrollable(keys, Orientation.Vertical)
            .pointerInput(s, playback, hidden) {
                detectTapGestures { at ->
                    val view = s.view ?: return@detectTapGestures
                    if (at.x < s.keysPx) return@detectTapGestures
                    val micros = view.microsAt(at.x - s.keysPx)
                    val reach = 10.dp.toPx()
                    val note = if (at.y < s.rulerPx) null else s.roll.noteAt(
                        micros, s.keyAt(at.y), (reach / view.pxPerSecond * 1e6).toLong(), if (s.rowPx < 2 * reach) 1 else 0, hidden,
                    )
                    s.selected = note
                    if (note == null) playback.seek(micros)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val view = s.view ?: return@Canvas
            drawGrid(s, view, bars, blackRow, line, side, label, measurer)
            clipRect(left = s.keysPx, top = s.rulerPx) { drawNotes(s, view, colors, hidden, picked, content) }
            drawKeys(s, side, line, label, measurer)
        }
        Canvas(Modifier.fillMaxSize()) {
            val x = s.keysPx + (s.view ?: return@Canvas).xOf(position())
            if (x >= s.keysPx && x <= size.width) drawLine(playhead, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        }
    }
}

private fun DrawScope.drawGrid(
    s: PianoRollState, view: RollView, bars: List<Long>, blackRow: Color, line: Color, ruler: Color, label: TextStyle, measurer: TextMeasurer,
) {
    for (key in s.lowest..s.highest) {
        val y = s.yOf(key)
        if (y + s.rowPx < s.rulerPx || y > size.height) continue
        if (key % 12 in BLACK_KEYS) drawRect(blackRow, Offset(s.keysPx, y), Size(size.width, s.rowPx))
        // Between B and C, where an octave starts.
        if (key % 12 == 0) drawLine(line, Offset(s.keysPx, y + s.rowPx), Offset(size.width, y + s.rowPx))
    }
    drawRect(ruler, size = Size(size.width, s.rulerPx))
    clipRect(left = s.keysPx) {
        val from = view.startMicros.toLong()
        fun mark(micros: Long, text: String) {
            val x = s.keysPx + view.xOf(micros)
            drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            drawText(measurer.measure(text, label), topLeft = Offset(x + 4.dp.toPx(), 4.dp.toPx()))
        }
        if (bars.isNotEmpty()) {
            val step = barStep(bars, view.pxPerSecond, 44.dp.toPx())
            val first = bars.binarySearch(from).let { if (it >= 0) it else (-it - 2).coerceAtLeast(0) }
            for (i in (first - first % step)..bars.lastIndex step step) {
                if (bars[i] > view.endMicros) break
                mark(bars[i], "${i + 1}")
            }
        } else {
            val step = secondStep(view.pxPerSecond, 56.dp.toPx()) * 1_000_000L
            for (at in (from / step * step)..minOf(view.endMicros, view.durationMicros) step step) mark(at, clock(at))
        }
    }
}

private fun DrawScope.drawNotes(
    s: PianoRollState, view: RollView, colors: List<Color>, hidden: Set<Int>, picked: Color, edge: Color,
) {
    val gap = 1.dp.toPx()
    val round = CornerRadius(2.dp.toPx())
    // Notes ending on a pixel already painted in their row and colour would change nothing.
    val painted = HashMap<Int, Float>()
    fun draw(i: Int, always: Boolean) {
        val note = s.roll.notes[i]
        val y = s.yOf(note.key)
        if (note.track in hidden || y + s.rowPx < s.rulerPx || y > size.height) return
        val left = s.keysPx + view.xOf(note.startMicros).coerceAtLeast(-10f)
        val right = maxOf(s.keysPx + view.xOf(note.endMicros).coerceAtMost(size.width), left + 2 * gap)
        val row = note.track shl 7 or note.key
        if (!always && right <= (painted[row] ?: -1f)) return
        painted[row] = right
        val at = Offset(left, y + gap)
        val box = Size(right - left, s.rowPx - 2 * gap)
        drawRoundRect(colors[note.track], at, box, round)
        // An edge keeps repeated and overlapping notes apart.
        if (box.width > 6 * gap) drawRoundRect(edge, at, box, round, Stroke(gap))
    }
    s.roll.forEachIn(view.startMicros.toLong(), view.endMicros) { draw(it, false) }
    s.selected?.let { i ->
        val note = s.roll.notes[i]
        draw(i, true)
        val left = s.keysPx + view.xOf(note.startMicros)
        val width = maxOf(view.xOf(note.endMicros) - view.xOf(note.startMicros), 4 * gap)
        drawRoundRect(picked, Offset(left - gap, s.yOf(note.key)), Size(width + 2 * gap, s.rowPx), round, Stroke(2 * gap))
    }
}

private fun DrawScope.drawKeys(s: PianoRollState, side: Color, line: Color, label: TextStyle, measurer: TextMeasurer) {
    clipRect(top = s.rulerPx, right = s.keysPx) {
        drawRect(side)
        // Every white key when there is room, otherwise the Cs.
        val all = s.rowPx >= 14.dp.toPx()
        for (key in s.lowest..s.highest) {
            if (key % 12 != 0 && (!all || key % 12 in BLACK_KEYS)) continue
            val text = measurer.measure(noteName(key), label)
            drawText(text, topLeft = Offset(s.keysPx - text.size.width - 6.dp.toPx(), s.yOf(key) + (s.rowPx - text.size.height) / 2))
        }
    }
    drawLine(line, Offset(s.keysPx, 0f), Offset(s.keysPx, size.height), 1.dp.toPx())
}

/** Step through the notes, what the picked one is, and zoom: everything the gestures do, as buttons. */
@Composable
private fun Tools(
    s: PianoRollState, playback: MidiPlayback, names: List<String>, hidden: Set<Int>, playing: Boolean, position: () -> Long,
) {
    val selected = s.selected
    Column(Modifier.fillMaxWidth().background(Sw.Sidebar).padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                selected?.let { describe(s.roll.notes[it], names, playback.bars) } ?: "Tap a note to see what it is, or anywhere else to move there",
                style = MaterialTheme.typography.bodySmall, color = if (selected != null) Sw.Text else Sw.TextDim,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (selected != null) TextButton(onClick = { playback.seek(s.roll.notes[selected].startMicros) }) { Text("Start here") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
            @Composable fun Step(by: Int, icon: ImageVector, name: String) {
                // Without a picked note there is always one to start from.
                val possible = remember(s, selected, hidden) {
                    if (selected == null) s.roll.step(-1, 1, 0, hidden) != null else s.roll.step(selected, by, 0, hidden) != null
                }
                IconButton(
                    onClick = {
                        val next = s.roll.step(selected, by, position(), hidden) ?: s.roll.step(selected, -by, position(), hidden).takeIf { selected == null }
                        if (next != null) { if (playing) s.following = false; s.select(next) }
                    },
                    enabled = possible,
                ) { Icon(icon, name) }
            }
            Step(-1, Icons.Rounded.SkipPrevious, "Previous note")
            Step(1, Icons.Rounded.SkipNext, "Next note")
            Box(Modifier.weight(1f)) {
                if (playing && !s.following) TextButton(onClick = { s.following = true }) { Text("Follow the music") }
            }
            val view = s.view
            fun zoom(factor: Float) {
                val v = s.view ?: return
                // Around the playhead when it is in view, so that it stays there.
                val x = v.xOf(position())
                s.zoom(factor, if (x in 0f..v.widthPx) x else v.widthPx / 2)
            }
            IconButton({ zoom(1 / 1.5f) }, enabled = view != null && view.pxPerSecond > view.minPxPerSecond) {
                Icon(Icons.Rounded.ZoomOut, "Zoom out")
            }
            IconButton({ zoom(1.5f) }, enabled = view != null && view.pxPerSecond < view.maxPxPerSecond) {
                Icon(Icons.Rounded.ZoomIn, "Zoom in")
            }
        }
    }
}

