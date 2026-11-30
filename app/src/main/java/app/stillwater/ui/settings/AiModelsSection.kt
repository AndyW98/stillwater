package app.stillwater.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ai.models.ModelRegistry
import app.stillwater.ai.models.ModelState
import app.stillwater.ai.models.ModelStore
import app.stillwater.ai.models.UseCase
import app.stillwater.ai.models.formatModelSize
import app.stillwater.ai.models.progressLabel
import app.stillwater.ai.models.sizeLine
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.launch

/** Settings → AI → "What do you want to use it for?": on-device use cases and their models (shown only with AI on). */
@Composable
internal fun AiUseCases(store: ModelStore) {
    val wifiOnly by store.wifiOnly.collectAsStateWithLifecycle()
    var customise by remember { mutableStateOf(false) }
    SettingsCard {
        Text("What do you want to use it for?", style = MaterialTheme.typography.titleSmall)
        offeredUseCases.forEach { UseCaseRow(store, it) }
        AiToggle("Download on Wi-Fi only", wifiOnly, subtitle = "Models are large; mobile data may cost you.", onChange = store::setWifiOnly)
        TextButton(onClick = { customise = !customise }) { Text(if (customise) "Customise models ⌄" else "Customise models ›") }
        if (customise) offeredUseCases.forEach { CustomModelRow(store, it) }
    }
}

/** Use cases the app can run on this device now (the others arrive with their engines). */
private val offeredUseCases get() = UseCase.entries.filter { it.available }

@Composable
private fun UseCaseRow(store: ModelStore, useCase: UseCase) {
    val selected by store.selected(useCase).collectAsStateWithLifecycle()
    val state by store.state(useCase).collectAsStateWithLifecycle()
    val spec = ModelRegistry.defaultFor(useCase)
    var askDelete by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val hasFiles = state !is ModelState.Missing && state !is ModelState.Failed
    val toggle = { on: Boolean ->
        when {
            on -> store.setSelected(useCase, true)
            hasFiles -> askDelete = true
            else -> {
                store.cancelSetup(useCase) // a failed set-up still holds its partial downloads
                store.setSelected(useCase, false)
            }
        }
    }

    Row(Modifier.fillMaxWidth().clickable { toggle(!selected) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = selected, onCheckedChange = toggle)
        Column(Modifier.weight(1f)) {
            Text(useCase.title, style = MaterialTheme.typography.bodyMedium)
            val custom = (state as? ModelState.Ready)?.isCustom == true
            Text(
                if (custom) "Using a file from this device" else sizeLine(spec),
                style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
            )
        }
    }
    if (selected) {
        Column(Modifier.fillMaxWidth().padding(start = 48.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (val s = state) {
                ModelState.Missing -> FilledTonalButton(onClick = { store.setUp(useCase) }, shape = MaterialTheme.shapes.medium) {
                    Text("Set up")
                }
                is ModelState.Downloading, is ModelState.Preparing -> {
                    val progress = if (s is ModelState.Downloading) s.progress else (s as ModelState.Preparing).progress
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(progressLabel(s).orEmpty(), style = MaterialTheme.typography.bodySmall, color = Sw.TextDim, modifier = Modifier.weight(1f))
                        TextButton(onClick = { store.cancelSetup(useCase) }) { Text("Cancel") }
                    }
                }
                is ModelState.Ready -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ready on this device", style = MaterialTheme.typography.bodySmall, color = Sw.Online, modifier = Modifier.weight(1f))
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Sw.Danger) }
                }
                is ModelState.Failed -> {
                    Text(s.message, style = MaterialTheme.typography.bodySmall, color = Sw.Danger)
                    FilledTonalButton(onClick = { store.setUp(useCase) }, shape = MaterialTheme.shapes.medium) { Text("Try again") }
                }
            }
        }
    }

    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Stop using this?") },
            text = { Text("Delete its model from this phone too? You can set it up again later.") },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    store.delete(useCase)
                    store.setSelected(useCase, false)
                }) { Text("Delete model", color = Sw.Danger) }
            },
            dismissButton = {
                TextButton(onClick = {
                    askDelete = false
                    store.setSelected(useCase, false)
                }) { Text("Keep it") }
            },
            containerColor = Sw.Sidebar,
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete the model?") },
            text = { Text("It frees about ${formatModelSize(spec.installedBytes)}. Setting it up again downloads ${formatModelSize(spec.downloadBytes)}.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; store.delete(useCase) }) { Text("Delete", color = Sw.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }
}

/** "Customise models ›": use a file from this device instead of the default, or go back to it. */
@Composable
private fun CustomModelRow(store: ModelStore, useCase: UseCase) {
    val state by store.state(useCase).collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var copying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            copying = true
            error = null
            scope.launch {
                try {
                    error = store.useCustom(useCase, uri.toString())
                } finally {
                    copying = false
                }
            }
        }
    }
    val custom = (state as? ModelState.Ready)?.isCustom == true
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(useCase.title, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (custom) "Model: a file from this device" else "Model: ${ModelRegistry.defaultFor(useCase).name} (default)",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
        )
        if (custom) {
            Text(
                "Files from this device aren't checked. If it isn't a matching model, the job fails when it starts.",
                style = MaterialTheme.typography.bodySmall, color = Sw.Warning,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !copying, shape = MaterialTheme.shapes.medium) {
                Text(if (copying) "Copying…" else "Use a file from this device")
            }
            if (custom) TextButton(onClick = { store.backToDefault(useCase) }) { Text("Back to default") }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sw.Danger) }
    }
}
