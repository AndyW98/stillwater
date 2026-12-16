package app.stillwater.ui.score

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.score.LoopEdit
import app.stillwater.score.LoopRange
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.PracticeSettings
import app.stillwater.score.ScorePlayer
import app.stillwater.ui.theme.Sw

/**
 * The loop's bars with a stepper at each end (#76): "Loop  [-] 5 [+]  to  [-] 8 [+]  [x]". Bar numbers are 1-based
 * here. [onChange] gets the new range, or null when it is closed. Shared by the score screen and the play-along bar.
 */
@Composable
internal fun LoopControls(loop: LoopRange, count: Int, onChange: (LoopRange?) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("Loop bars", style = MaterialTheme.typography.labelLarge, color = Sw.Text, modifier = Modifier.padding(start = 8.dp))
        Stepper("Loop start", loop.first + 1, { onChange(LoopEdit.moveFirst(loop, -1)) }, { onChange(LoopEdit.moveFirst(loop, 1)) })
        Text("to", style = MaterialTheme.typography.labelLarge, color = Sw.TextDim)
        Stepper("Loop end", loop.last + 1, { onChange(LoopEdit.moveLast(loop, -1, count)) }, { onChange(LoopEdit.moveLast(loop, 1, count)) })
        IconButton(onClick = { onChange(null) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Stop looping") }
    }
}

@Composable
private fun Stepper(what: String, value: Int, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onLess, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Remove, "$what earlier") }
        Text("$value", style = MaterialTheme.typography.labelLarge, color = Sw.Text)
        IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Add, "$what later") }
    }
}

/**
 * Practice controls under the score (#49, #76, #87): play or pause, a tempo that can change while playing (− / + or
 * typed), and switches for the metronome (independent of playback: it clicks while stopped or paused, and playback
 * comes in on its beat), a one-bar count-in, looping a range of bars, skipping rest bars, following repeats, the
 * notes' sound and (for a transposing part) concert or written pitch. The tempo, metronome, notes and loop take
 * effect at once; the rest change only while stopped. A tap on a note while not editing sets the bar to start from.
 * Playing the notes and the cursor need a device; the timing is [app.stillwater.score.ScorePlayback].
 */
@Composable
internal fun PracticeBar(
    session: PlayAlongSession, startBar: Int?, onClearStart: () -> Unit, onPlayPause: () -> Unit,
) {
    val state by session.state.collectAsStateWithLifecycle()
    val settings by session.settings.collectAsStateWithLifecycle()
    val loop by session.loop.collectAsStateWithLifecycle()
    val start by session.start.collectAsStateWithLifecycle()
    val idle = state == ScorePlayer.State.STOPPED
    val voice = session.voiceChoice(settings.voice)
    var chooseVoice by remember { mutableStateOf(false) }
    var transposeOpen by remember { mutableStateOf(false) }
    var tempoNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tempoNote) { if (tempoNote != null) { delay(5000); tempoNote = null } }
    val accent by remember(session) { session.metronome?.accent ?: kotlinx.coroutines.flow.MutableStateFlow(true) }.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().background(Sw.Sidebar).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPlayPause) {
                val playing = state == ScorePlayer.State.PLAYING
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play")
            }
            if (!idle) TextButton(onClick = session::stop) { Text("Stop") }
            TempoControl(session) { tempoNote = it }
            Box(Modifier.weight(1f).padding(start = 8.dp)) {
                WaitingForBeat(session) {
                    Text(
                        if (loop != null) "Looping" else startBar?.let { "From bar $it" } ?: "From the start",
                        style = MaterialTheme.typography.labelMedium, color = Sw.TextDim,
                    )
                }
            }
            if (startBar != null && idle && loop == null) TextButton(onClick = onClearStart) { Text("Clear") }
        }
        tempoNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sw.Warning, modifier = Modifier.padding(horizontal = 8.dp)) }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (session.voices.size > 1) {
                Box {
                    val together = settings.voice == null && session.defaultGroupLabel != null
                    TextButton(onClick = { chooseVoice = true }, enabled = idle) {
                        Text(session.defaultGroupLabel?.takeIf { together } ?: voice?.label ?: "Part and voice")
                    }
                    DropdownMenu(expanded = chooseVoice, onDismissRequest = { chooseVoice = false }) {
                        PracticeVoiceOptions(session, settings, idle, onSelected = { chooseVoice = false })
                    }
                }
            }
            MetronomeChip(session, Modifier.padding(end = 8.dp))
            if (settings.metronome && session.metronome != null) {
                FilterChip(accent, { session.metronome.setAccent(!accent) }, { Text("Accent beat 1") }, Modifier.padding(end = 8.dp))
            }
            FilterChip(settings.countIn, { session.updateSettings { it.copy(countIn = !it.countIn) } }, { Text("Count-in") }, Modifier.padding(end = 8.dp), enabled = idle)
            FilterChip(
                loop != null, { session.setLoop(if (loop == null) LoopEdit.around(startBar?.minus(1) ?: start, session.measureCount) else null) },
                { Text("Loop") }, Modifier.padding(end = 8.dp),
            )
            if (session.hasRestBars) {
                FilterChip(settings.skipRests, { session.updateSettings { it.copy(skipRests = !it.skipRests) } }, { Text("Skip rests") }, Modifier.padding(end = 8.dp), enabled = idle)
            }
            if (session.hasJumps) {
                FilterChip(settings.repeats, { session.updateSettings { it.copy(repeats = !it.repeats) } }, { Text("Repeats") }, Modifier.padding(end = 8.dp), enabled = idle)
            }
            FilterChip(settings.notes, { session.updateSettings { it.copy(notes = !it.notes) } }, { Text("Notes") }, Modifier.padding(end = 8.dp))
            val offset = session.soundingOffset(settings)
            FilterChip(
                offset != 0 || !settings.transposition.isOriginal, { transposeOpen = true },
                { Text(transpositionLabel(offset, settings.transposition)) }, Modifier.padding(end = 8.dp),
            )
            if (voice?.transposes == true) {
                FilterChip(settings.concert, { session.updateSettings { it.copy(concert = !it.concert) } }, { Text(if (settings.concert) "Concert pitch" else "Written pitch") }, enabled = idle)
            }
        }
        if (transposeOpen) TranspositionDialog(session) { transposeOpen = false }
        loop?.let { range ->
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                LoopControls(range, session.measureCount, session::setLoop)
                FilterChip(
                    settings.loopCountIn, { session.updateSettings { it.copy(loopCountIn = !it.loopCountIn) } },
                    { Text("Count-in each time") }, Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

/** Shared part/voice and backing controls for the score and linked-page players. */
@Composable
internal fun PracticeVoiceOptions(
    session: PlayAlongSession, settings: PracticeSettings, enabled: Boolean, onSelected: () -> Unit,
) {
    val selected = session.voiceChoice(settings.voice)?.id
    // A grand-staff score sounds both staves until a voice is chosen (#112).
    val together = settings.voice == null && session.defaultGroupLabel != null
    session.defaultGroupLabel?.let { label ->
        DropdownMenuItem(
            text = { Text(label) },
            enabled = enabled,
            trailingIcon = {
                if (together) Icon(Icons.Rounded.Check, "Selected", tint = Sw.Accent)
            },
            onClick = {
                session.updateSettings { it.copy(voice = null) }
                onSelected()
            },
        )
    }
    session.voices.forEach { choice ->
        DropdownMenuItem(
            text = { Text(choice.label) },
            enabled = enabled,
            trailingIcon = {
                if (choice.id == selected && !together) Icon(Icons.Rounded.Check, "Selected", tint = Sw.Accent)
            },
            onClick = {
                session.updateSettings { it.copy(voice = choice.id) }
                onSelected()
            },
        )
    }
    if (session.offersAccompaniment) DropdownMenuItem(
        text = { Text("Accompaniment") },
        enabled = enabled,
        trailingIcon = {
            if (settings.accompaniment) Icon(Icons.Rounded.Check, "On", tint = Sw.Accent)
        },
        onClick = {
            session.updateSettings { it.copy(accompaniment = !it.accompaniment) }
            onSelected()
        },
    )
}
