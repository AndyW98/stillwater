package app.stillwater.ui.reader

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.AppContainer
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalFile
import app.stillwater.recording.ScoreRecorder
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.ScoreRecordingEntry
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** The Stop button while this score is recording. Starting is from Reader options → Record this score. */
@Composable
internal fun StopRecordingAction(recorder: ScoreRecorder, fileId: String) {
    val recording by recorder.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { recorder.stop(fileId) }
    DisposableEffect(recorder, fileId) { onDispose { recorder.stop(fileId) } }
    if (recording?.scoreId == fileId) {
        IconButton(onClick = { recorder.stop(fileId) }) {
            Icon(Icons.Rounded.Stop, contentDescription = "Stop recording", tint = Sw.Danger)
        }
    }
}

/** Sound check and Start, opened from the Reader options menu. */
@Composable
internal fun RecordOptionsDialog(container: AppContainer, fileId: String, score: LocalFile?, onDismiss: () -> Unit) {
    val recorder = container.scoreRecorder
    val soundCheck = container.soundCheck
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val recording by recorder.state.collectAsStateWithLifecycle()
    val meter by soundCheck.meter.collectAsStateWithLifecycle()
    val soundCheckMessage by soundCheck.message.collectAsStateWithLifecycle()
    val currentScore by rememberUpdatedState(score)
    var pending by remember { mutableStateOf<PendingAction?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pending
        pending = null
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || action == null) return@rememberLauncherForActivityResult
        when (action) {
            PendingAction.SOUND_CHECK -> soundCheck.start(deviceId = null, microphoneAllowed = granted)
            PendingAction.RECORD -> {
                currentScore?.let { recorder.start(it, microphoneAllowed = granted) }
                if (granted) onDismiss()
            }
        }
    }
    fun allowed() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun request(action: PendingAction, run: () -> Unit) {
        if (allowed()) run() else { pending = action; permission.launch(Manifest.permission.RECORD_AUDIO) }
    }
    // The microphone is released when the dialog goes or the reader stops.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { soundCheck.stop() }
    DisposableEffect(soundCheck) { onDispose { soundCheck.stop() } }

    val busy = recording != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record this score") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Check the level before you play: Sound check listens without saving anything.", color = Sw.TextDim)
                meter?.let { LevelMeterWithNotice(it, soundCheck = true, onAcknowledge = soundCheck::acknowledgeClip) }
                soundCheckMessage?.let { Text(it, color = Sw.Danger) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { if (meter != null) soundCheck.stop() else request(PendingAction.SOUND_CHECK) { soundCheck.start(null, true) } },
                ) { Text(if (meter != null) "Stop sound check" else "Sound check") }
            }
        },
        confirmButton = {
            TextButton(enabled = score?.status == IngestStatus.READY && !busy, onClick = {
                val item = score ?: return@TextButton
                soundCheck.stop()
                request(PendingAction.RECORD) { recorder.start(item, microphoneAllowed = true); onDismiss() }
            }) { Text("Start recording") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Sw.Sidebar,
    )
}

private enum class PendingAction { SOUND_CHECK, RECORD }

@Composable
internal fun ScoreRecordingIndicator(recorder: ScoreRecorder, fileId: String) {
    val recording by recorder.state.collectAsStateWithLifecycle()
    val meter by recorder.meter.collectAsStateWithLifecycle()
    val elapsedMs = recording?.takeIf { it.scoreId == fileId }?.elapsedMs ?: return
    val seconds = elapsedMs / 1000
    val elapsed = remember(seconds) { String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("\u25CF Recording $elapsed", color = Sw.Danger)
        meter?.let { LevelMeterWithNotice(it, soundCheck = false, onAcknowledge = recorder::acknowledgeClip, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
internal fun ScoreRecordingsDialog(
    flow: Flow<List<ScoreRecordingEntry>>,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val recordings by flow.collectAsStateWithLifecycle(emptyList())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recordings of this score") },
        text = {
            if (recordings.isEmpty()) Text("No recordings yet.")
            else LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(recordings, key = { it.id }) { recording ->
                    TextButton(
                        onClick = { onDismiss(); onOpen(recording.id) },
                        modifier = if (recording.partOf != null) Modifier.padding(start = 24.dp) else Modifier,
                    ) { Text(recording.title) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Sw.Sidebar,
    )
}
