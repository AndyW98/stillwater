package app.stillwater.ui.reader

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalFile
import app.stillwater.recording.ScoreRecorder
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.ScoreRecordingEntry
import kotlinx.coroutines.flow.Flow
import java.util.Locale

@Composable
internal fun RecordScoreAction(recorder: ScoreRecorder, fileId: String, score: LocalFile?) {
    val recording by recorder.state.collectAsStateWithLifecycle()
    val currentScore by rememberUpdatedState(score)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            currentScore?.let { recorder.start(it, microphoneAllowed = granted) }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { recorder.stop(fileId) }
    DisposableEffect(recorder, fileId) { onDispose { recorder.stop(fileId) } }

    val active = recording?.takeIf { it.scoreId == fileId }
    if (active != null) {
        IconButton(onClick = { recorder.stop(fileId) }) {
            Icon(Icons.Rounded.Stop, contentDescription = "Stop recording", tint = Sw.Danger)
        }
    } else {
        IconButton(enabled = score?.status == IngestStatus.READY && recording == null, onClick = {
            val item = score ?: return@IconButton
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                recorder.start(item, microphoneAllowed = true)
            } else {
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Icon(Icons.Rounded.Mic, contentDescription = "Record this score") }
    }
}

@Composable
internal fun ScoreRecordingIndicator(recorder: ScoreRecorder, fileId: String) {
    val recording by recorder.state.collectAsStateWithLifecycle()
    val elapsedMs = recording?.takeIf { it.scoreId == fileId }?.elapsedMs ?: return
    val seconds = elapsedMs / 1000
    val elapsed = remember(seconds) { String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60) }
    Text(
        "● Recording $elapsed", color = Sw.Danger,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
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
