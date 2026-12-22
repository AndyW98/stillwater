package app.stillwater.ui.midi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiFormat
import app.stillwater.midi.MidiSummary
import app.stillwater.score.LoopEdit
import app.stillwater.score.LoopRange
import app.stillwater.score.Metronome
import app.stillwater.synth.AndroidPlaybackFocus
import app.stillwater.synth.BundledSounds
import app.stillwater.synth.Performance
import app.stillwater.synth.PerformancePlayer
import app.stillwater.synth.PlayRange
import app.stillwater.synth.PlaybackFocus
import app.stillwater.synth.SoundSet
import app.stillwater.synth.performance
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.score.BeatLights
import app.stillwater.ui.score.LoopControls
import app.stillwater.ui.score.rememberMetronome
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Playing one open MIDI file (#101): which pattern, its bars, and the loading before the first note. */
internal class MidiPlayback(
    private val file: MidiFile, val metronome: Metronome, sounds: SoundSet, focus: PlaybackFocus,
    private val scope: CoroutineScope, private val onMessage: (String) -> Unit,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    val player = PerformancePlayer(metronome, sounds, focus, worker)

    /** The patterns that have notes, when the file holds several instead of one piece. */
    val patterns: List<Int> =
        if (file.format != MidiFormat.INDEPENDENT) emptyList()
        else file.tracks.indices.filter { i -> file.tracks[i].events.any { it is app.stillwater.midi.MidiEvent.NoteOn } }

    var pattern by mutableStateOf(patterns.firstOrNull())
        private set
    /** Null until the file has been laid out in time. */
    var piece by mutableStateOf<Performance?>(null)
        private set
    /** Where each bar starts; empty for a file timed by the clock. */
    var bars by mutableStateOf<List<Long>>(emptyList())
        private set
    var loadingSounds by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var loop by mutableStateOf<LoopRange?>(null)
        private set
    /** Goes up whenever the place changes other than by playing, for the views that show it. */
    var moves by mutableIntStateOf(0)
        private set
    private var starting: Job? = null

    init { layOut() }

    private fun layOut() {
        val chosen = pattern
        scope.launch {
            val laidOut = withContext(worker) { file.performance(chosen) }
            if (chosen != pattern) return@launch
            player.load(laidOut)
            loop = null
            moves++
            bars = laidOut.beats.filter { it.index == 0 }.map { it.micros }
            piece = laidOut
        }
    }

    /** Jumps to [micros], playing on if it was playing. */
    fun seek(micros: Long) {
        player.seek(micros)
        moves++
    }

    fun choosePattern(index: Int) {
        if (index == pattern) return
        starting?.cancel()
        player.stop()
        pattern = index
        piece = null
        layOut()
    }

    fun toggle() {
        if (player.state.value == PerformancePlayer.State.PLAYING) return player.pause()
        if (piece == null || starting?.isActive == true) return
        starting = scope.launch {
            try {
                loadingSounds = true
                player.prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch onMessage("Couldn't load the instrument sounds")
            } finally {
                loadingSounds = false
            }
            if (!player.play()) onMessage("Can't play while a call or another app is using the sound")
        }
    }

    /** One step of 10% slower ([by] -1) or faster. */
    fun stepSpeed(by: Int) = changeSpeed(((speed * 20).roundToInt() + 2 * by) / 20.0)

    fun changeSpeed(value: Double) {
        player.setSpeed(value)
        speed = player.speed.toFloat()
    }

    fun changeLoop(range: LoopRange?) {
        val duration = piece?.durationMicros ?: return
        if (range != null && bars.isEmpty()) return
        player.setLoop(range?.let { PlayRange(bars[it.first], bars.getOrNull(it.last + 1) ?: duration) })
        loop = range
        moves++
    }

    fun barAt(micros: Long): Int = bars.indexOfLast { it <= micros }.coerceAtLeast(0)

    /** The app going to the background, also while the sounds are still loading. */
    fun silence() {
        starting?.cancel()
        player.silence()
    }

    fun close() {
        starting?.cancel()
        player.stop()
    }
}

@Composable
internal fun rememberMidiPlayback(file: MidiFile, onMessage: (String) -> Unit): MidiPlayback {
    val container = appContainer()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val metronome = rememberMetronome()
    val message by rememberUpdatedState(onMessage)
    val playback = remember(file) {
        MidiPlayback(file, metronome, BundledSounds.whenNeeded { container.openInstrumentSounds() }, AndroidPlaybackFocus(context), scope, { message(it) })
    }
    DisposableEffect(playback) { onDispose { playback.close() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.silence() }
    return playback
}

/** Play or pause, the place in the piece, its speed, and the metronome and loop when the file has bars. */
@Composable
internal fun MidiPlayBar(
    playback: MidiPlayback, summary: MidiSummary,
    /** The screen around it already stays on (Concert Mode, also in silence), so the bar leaves that alone. */
    staysOn: Boolean = false,
) {
    val player = playback.player
    val state by player.state.collectAsStateWithLifecycle()
    val playing = state == PerformancePlayer.State.PLAYING
    val clicking by playback.metronome.running.collectAsStateWithLifecycle()
    val piece = playback.piece
    var position by remember { mutableLongStateOf(0L) }
    var waiting by remember { mutableStateOf(false) }
    var dragged by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(playback, piece, state, playback.moves) {
        do {
            position = player.positionMicros()
            waiting = player.waiting()
            delay(50)
        } while (playing)
    }
    val view = LocalView.current
    if (!staysOn) DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
    val duration = piece?.durationMicros ?: 0
    val shown = dragged?.toLong() ?: position
    Column(Modifier.fillMaxWidth().background(Sw.Sidebar).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = playback::toggle, enabled = piece != null) {
                if (playback.loadingSounds) {
                    CircularProgressIndicator(Modifier.size(22.dp).semantics { contentDescription = "Loading the instrument sounds" }, strokeWidth = 2.dp)
                } else {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play")
                }
            }
            Slider(
                value = shown.toFloat().coerceIn(0f, duration.toFloat()), valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                enabled = piece != null,
                onValueChange = { dragged = it },
                onValueChangeFinished = {
                    dragged?.let { playback.seek(it.toLong()); position = player.positionMicros() }
                    dragged = null
                },
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = "Position"
                    stateDescription = "${clock(shown)} of ${clock(duration)}"
                },
            )
            Text(
                "${clock(shown)} / ${clock(duration)}", style = MaterialTheme.typography.labelMedium, color = Sw.TextDim,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (playback.patterns.size > 1) PatternMenu(playback, summary)
            IconButton(onClick = { playback.stepSpeed(-1) }) { Icon(Icons.Rounded.Remove, "Slower") }
            val percent = (playback.speed * 100).roundToInt()
            // Reading the speed here keeps the tempo beside it up to date.
            val tempo = piece?.let { player.quartersPerMinute(shown) }?.let { " · ♩ = ${it.roundToInt()}" }.orEmpty()
            Text(
                "$percent%$tempo", style = MaterialTheme.typography.labelLarge, color = Sw.Text,
                modifier = Modifier
                    .semantics { contentDescription = "Speed $percent percent$tempo. Tap for the original speed" }
                    .clickable { playback.changeSpeed(1.0) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            )
            IconButton(onClick = { playback.stepSpeed(1) }) { Icon(Icons.Rounded.Add, "Faster") }
            val loop = playback.loop
            if (playback.bars.isNotEmpty()) {
                FilterChip(
                    clicking, { playback.metronome.setRunning(!clicking) }, { Text("Metronome") }, Modifier.padding(horizontal = 8.dp),
                    trailingIcon = if (clicking) ({ BeatLights(playback.metronome) }) else null,
                )
                FilterChip(
                    loop != null,
                    { playback.changeLoop(if (loop == null) LoopEdit.around(playback.barAt(position), playback.bars.size) else null) },
                    { Text("Loop") }, Modifier.padding(end = 8.dp),
                )
                if (loop != null) LoopControls(loop, playback.bars.size, playback::changeLoop)
                Text(
                    if (waiting) "Waiting for the beat…" else "Bar ${playback.barAt(shown) + 1} of ${playback.bars.size}",
                    style = MaterialTheme.typography.labelMedium, color = if (waiting) Sw.Accent else Sw.TextDim,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun PatternMenu(playback: MidiPlayback, summary: MidiSummary) {
    var open by remember { mutableStateOf(false) }
    fun label(i: Int) = summary.tracks.getOrNull(i)?.name ?: "Pattern ${i + 1}"
    Box {
        TextButton(onClick = { open = true }) { Text(playback.pattern?.let(::label).orEmpty()) }
        DropdownMenu(open, { open = false }) {
            playback.patterns.forEach { i -> DropdownMenuItem({ Text(label(i)) }, { open = false; playback.choosePattern(i) }) }
        }
    }
}

internal fun clock(micros: Long) = formatDuration(micros / 1000) ?: "0:00"
