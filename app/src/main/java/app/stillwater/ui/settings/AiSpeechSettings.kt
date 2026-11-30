package app.stillwater.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.models.ModelRegistry
import app.stillwater.ai.models.ModelState
import app.stillwater.ai.models.UseCase
import app.stillwater.ai.models.progressLabel
import app.stillwater.ai.models.sizeLine
import app.stillwater.ai.speech.SpeechBackend
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw

@Composable
internal fun AiSpeechSettings(vm: AiSettingsViewModel, connections: List<AiConnectionEntity>, working: Boolean) {
    val speech by vm.speech.collectAsStateWithLifecycle()
    val serverInput = speech.input == SpeechBackend.SERVER
    val serverOutput = speech.output == SpeechBackend.SERVER
    SettingsCard {
        Text("Speech", style = MaterialTheme.typography.titleSmall)
        SpeechChoice("Speech to text", speech.input, SpeechBackend.entries.filter { it.listens }, !working) {
            vm.setSpeech(speech.copy(input = it))
        }
        SpeechChoice("Text to speech", speech.output, SpeechBackend.entries.filter { it.speaks }, !working) {
            vm.setSpeech(speech.copy(output = it))
        }
        if (speech.input == SpeechBackend.ON_DEVICE) OnDeviceSpeechNote()
        if (serverInput) {
            SpeechConnection("Transcription connection", speech.inputConnectionId, connections, !working) {
                vm.setSpeech(speech.copy(inputConnectionId = it))
            }
            OutlinedTextField(
                speech.transcriptionModel, { vm.setSpeech(speech.copy(transcriptionModel = it)) }, Modifier.fillMaxWidth(),
                enabled = !working, singleLine = true, label = { Text("Transcription model") },
            )
        }
        if (serverOutput) {
            SpeechConnection("Speech connection", speech.outputConnectionId, connections, !working) {
                vm.setSpeech(speech.copy(outputConnectionId = it))
            }
            OutlinedTextField(
                speech.speechModel, { vm.setSpeech(speech.copy(speechModel = it)) }, Modifier.fillMaxWidth(),
                enabled = !working, singleLine = true, label = { Text("Speech model") },
            )
            OutlinedTextField(
                speech.voice, { vm.setSpeech(speech.copy(voice = it)) }, Modifier.fillMaxWidth(),
                enabled = !working, singleLine = true, label = { Text("Voice") },
            )
        }
        if (speech.input == SpeechBackend.ANDROID || speech.output == SpeechBackend.ANDROID) {
            Text("Android uses your device's selected speech services.", color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SpeechChoice(
    label: String, selected: SpeechBackend, options: List<SpeechBackend>, enabled: Boolean, onChange: (SpeechBackend) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled, onClick = { expanded = true }) { Text("$label · ${selected.label}") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { backend ->
                DropdownMenuItem(text = { Text(backend.label) }, onClick = { expanded = false; onChange(backend) })
            }
        }
    }
}

/** Speech to text on this device needs the "Speak to the assistant" model: say whether it's ready, offer Set up. */
@Composable
private fun OnDeviceSpeechNote() {
    val store = appContainer().modelStore
    val state by store.state(UseCase.SPEAK_TO_ASSISTANT).collectAsStateWithLifecycle()
    when (val s = state) {
        is ModelState.Ready -> Text(
            "Transcribed on this phone; nothing is sent anywhere.", color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall,
        )
        is ModelState.Downloading, is ModelState.Preparing -> Text(
            "Setting up ${UseCase.SPEAK_TO_ASSISTANT.title}: ${progressLabel(s).orEmpty()}",
            color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall,
        )
        is ModelState.Failed, ModelState.Missing -> {
            Text(
                "Needs the ${UseCase.SPEAK_TO_ASSISTANT.title} model (${sizeLine(ModelRegistry.defaultFor(UseCase.SPEAK_TO_ASSISTANT))}).",
                color = Sw.Warning, style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { store.setUp(UseCase.SPEAK_TO_ASSISTANT) }) { Text("Set up speech model") }
        }
    }
}

@Composable
private fun SpeechConnection(
    label: String, selectedId: String?, connections: List<AiConnectionEntity>, enabled: Boolean, onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val name = if (selectedId == null) "Chat connection"
        else connections.firstOrNull { it.id == selectedId }?.name ?: "Connection unavailable"
    Box {
        TextButton(enabled = enabled, onClick = { expanded = true }) { Text("$label · $name") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Use chat connection") }, onClick = { onChange(null); expanded = false })
            connections.forEach { option ->
                DropdownMenuItem(text = { Text(option.name) }, onClick = { onChange(option.id); expanded = false })
            }
        }
    }
}
