package app.stillwater.ui.isolation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.isolation.IsolationStatus
import app.stillwater.ai.models.ModelRegistry
import app.stillwater.ai.models.ModelState
import app.stillwater.isolation.MvsepStems
import app.stillwater.ai.models.UseCase
import app.stillwater.ai.models.formatModelSize
import app.stillwater.isolation.isolationLabel
import app.stillwater.isolation.suggestions
import app.stillwater.ui.appContainer
import app.stillwater.ui.player.ActionButton
import app.stillwater.ui.theme.Sw

/**
 * The player's "Isolate a part…" action and the progress line under it, for a ready recording on this device.
 * Shown only while AI is on.
 */
@Composable
fun IsolatePartEntry(recordingId: String) {
    val container = appContainer()
    val aiOn by container.aiSettings.enabled.collectAsStateWithLifecycle()
    if (!aiOn) return
    var open by remember { mutableStateOf(false) }
    val state by container.modelStore.state(UseCase.ISOLATE_PART).collectAsStateWithLifecycle()
    val recent by container.instrumentHistory.recent.collectAsStateWithLifecycle()
    ActionButton(Icons.Rounded.GraphicEq, "Isolate a part…") { open = true }
    if (open) {
        IsolatePartSheet(
            state = state,
            recent = recent,
            onDismiss = { open = false },
            onSetUp = { container.modelStore.setUp(UseCase.ISOLATE_PART) },
            onStart = { instrument ->
                container.instrumentHistory.used(instrument)
                container.partIsolation.enqueue(recordingId, instrument)
                open = false
            },
        )
    }
}

/**
 * Under the player: "Isolating clarinet… 35%" (or "Waiting to isolate clarinet…") with Cancel while a job for
 * [recordingId] is queued or runs, and why the last one failed (with Dismiss).
 */
@Composable
fun IsolatePartProgress(recordingId: String) {
    val container = appContainer()
    val aiOn by container.aiSettings.enabled.collectAsStateWithLifecycle()
    if (!aiOn) return
    val status by remember(recordingId) { container.partIsolation.status(recordingId) }.collectAsStateWithLifecycle(null)
    var dismissed by remember(recordingId) { mutableStateOf(emptySet<String>()) }
    val s = status ?: return
    if (s is IsolationStatus.Failed && s.workId in dismissed) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            isolationLabel(s),
            color = if (s is IsolationStatus.Failed) Sw.Danger else Sw.TextDim,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (s is IsolationStatus.Failed) {
            TextButton(onClick = { dismissed = dismissed + s.workId }) { Text("Dismiss") }
        } else {
            TextButton(onClick = { container.partIsolation.cancel(recordingId) }) { Text("Cancel") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun IsolatePartSheet(
    state: ModelState,
    recent: List<String>,
    onDismiss: () -> Unit,
    onSetUp: () -> Unit,
    onStart: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val available = MvsepStems.stemFor(typed) != null
    val ready = state is ModelState.Ready
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Sw.Sidebar) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Isolate a part", style = MaterialTheme.typography.titleLarge)
            Text(
                "Makes a new recording with just one instrument. It runs on this phone and takes a while.",
                style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
            )
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Instrument") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                shape = MaterialTheme.shapes.medium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions(recent, typed).forEach { name ->
                    FilterChip(selected = typed.equals(name, ignoreCase = true), onClick = { typed = name }, label = { Text(name) })
                }
            }
            if (typed.isNotBlank() && !available) {
                Text("Not available for this instrument", style = MaterialTheme.typography.bodySmall, color = Sw.Danger)
            }
            when (state) {
                is ModelState.Ready -> Unit
                is ModelState.Downloading -> Text("Downloading the model… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                is ModelState.Preparing -> Text("Preparing the model… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                is ModelState.Failed -> Text(state.message, style = MaterialTheme.typography.bodySmall, color = Sw.Danger)
                ModelState.Missing -> Unit
            }
            val busy = state is ModelState.Downloading || state is ModelState.Preparing
            if (ready) {
                Button(
                    onClick = { onStart(typed.trim()) },
                    enabled = typed.isNotBlank() && available,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                ) { Text("Start") }
            } else {
                val size = formatModelSize(ModelRegistry.defaultFor(UseCase.ISOLATE_PART).downloadBytes)
                Button(
                    onClick = onSetUp,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                ) { Text(if (busy) "Setting up…" else "Set up ($size download)") }
            }
        }
    }
}
