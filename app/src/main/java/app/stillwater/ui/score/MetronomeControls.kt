package app.stillwater.ui.score

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.audio.AudioTrackPcmStream
import app.stillwater.score.Beat
import app.stillwater.score.Metronome
import app.stillwater.score.PcmStream
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.ScorePlayer
import app.stillwater.score.TempoInput
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.delay

/** Makes the audio output that playback and the metronome sound on; tests pass one they drive. */
internal val LocalPcmOutput = staticCompositionLocalOf<() -> PcmStream> { ::AudioTrackPcmStream }

/** The screen's metronome (#87), released when the screen goes. Its sound needs a device. */
@Composable
internal fun rememberMetronome(): Metronome {
    val output = LocalPcmOutput.current
    val metronome = remember {
        val main = Handler(Looper.getMainLooper())
        Metronome(output()) { main.post(it) }
    }
    DisposableEffect(metronome) { onDispose { metronome.release() } }
    return metronome
}

/**
 * The shared tempo (#87): "− ♩ = 100 +". A tap on the number turns it into a field: Done, Enter or leaving it
 * commits ([TempoInput.parse]); a corrected or rejected value is explained through [onNote] and the old tempo (and the
 * click) carries on. Both ways change the one tempo the metronome and playback use.
 */
@Composable
internal fun TempoControl(session: PlayAlongSession, onNote: (String?) -> Unit) {
    val settings by session.settings.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { session.updateSettings { it.copy(tempo = TempoInput.step(it.tempo, -1)) } }) { Icon(Icons.Rounded.Remove, "Slower") }
        if (editing) {
            TempoField(settings.tempo) { result ->
                editing = false
                session.updateSettings { it.copy(tempo = result.bpm) }
                onNote(result.note)
            }
        } else {
            Text(
                "♩ = ${settings.tempo}", style = MaterialTheme.typography.labelLarge, color = Sw.Text,
                modifier = Modifier
                    .semantics { contentDescription = "Tempo ${settings.tempo}. Tap to type a tempo" }
                    .clickable { onNote(null); editing = true }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
        IconButton(onClick = { session.updateSettings { it.copy(tempo = TempoInput.step(it.tempo, 1)) } }) { Icon(Icons.Rounded.Add, "Faster") }
    }
}

@Composable
private fun TempoField(current: Int, onDone: (TempoInput.Result) -> Unit) {
    val initial = current.toString()
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(false) }
    fun commit() { if (!committed) { committed = true; onDone(TempoInput.parse(text.text, current)) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = text, onValueChange = { text = it.copy(text = it.text.take(8)) }, singleLine = true,
        textStyle = MaterialTheme.typography.labelLarge.copy(color = Sw.Text, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(Sw.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier
            .width(64.dp)
            .focusRequester(focus)
            .onFocusChanged { if (focused && !it.isFocused) commit(); focused = it.isFocused }
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.NumPadEnter)) { commit(); true } else false
            }
            .semantics { contentDescription = "Tempo in beats per minute" }
            .border(1.dp, Sw.Accent, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

/**
 * The metronome switch (#87), with the metre and a light per beat while it clicks. It clicks while stopped or paused
 * too; switching it never starts or stops the music.
 */
@Composable
internal fun MetronomeChip(session: PlayAlongSession, modifier: Modifier = Modifier) {
    val settings by session.settings.collectAsStateWithLifecycle()
    val metronome = session.metronome
    FilterChip(
        settings.metronome, { session.setMetronome(!settings.metronome) }, { Text("Metronome") }, modifier,
        trailingIcon = if (settings.metronome && metronome != null) ({ BeatLights(metronome) }) else null,
    )
}

/** The metre ("3/4") and a dot per beat, the sounding one lit; beat 1 larger. Follows the click about 30 times a second. */
@Composable
internal fun BeatLights(metronome: Metronome) {
    val meter by metronome.meter.collectAsStateWithLifecycle()
    var beat by remember { mutableStateOf<Beat?>(null) }
    LaunchedEffect(metronome) { while (true) { beat = metronome.beat(); delay(33) } }
    val shown = beat?.meter ?: meter
    Row(Modifier.semantics { contentDescription = "Metre $shown" }, verticalAlignment = Alignment.CenterVertically) {
        Text("$shown", style = MaterialTheme.typography.labelSmall, color = Sw.TextDim, modifier = Modifier.padding(end = 4.dp))
        repeat(shown.beats.coerceAtMost(12)) { i ->
            val lit = beat?.index == i
            Box(
                Modifier.padding(horizontal = 1.dp).size(if (i == 0) 7.dp else 5.dp)
                    .background(if (lit) Sw.Accent else Sw.TextDim.copy(alpha = 0.35f), CircleShape),
            )
        }
    }
}

/** "Waiting for the beat…" while playback waits to come in on the metronome (#87); [otherwise] the rest of the time. */
@Composable
internal fun WaitingForBeat(session: PlayAlongSession, modifier: Modifier = Modifier, otherwise: @Composable () -> Unit = {}) {
    val state by session.state.collectAsStateWithLifecycle()
    val jumps by session.jumps.collectAsStateWithLifecycle()
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(session, state, jumps) {
        waiting = false
        if (session.metronome == null) return@LaunchedEffect
        while (state == ScorePlayer.State.PLAYING) {
            waiting = session.waiting()
            if (!waiting) break
            delay(33)
        }
        waiting = false
    }
    if (waiting) Text("Waiting for the beat…", style = MaterialTheme.typography.labelMedium, color = Sw.Accent, modifier = modifier)
    else otherwise()
}
