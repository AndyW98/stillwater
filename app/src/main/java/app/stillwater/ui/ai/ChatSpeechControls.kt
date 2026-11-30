package app.stillwater.ui.ai

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ai.AiKeyException
import app.stillwater.ai.agent.ChatSession
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.speech.SpeechBackend
import app.stillwater.ai.speech.listenTimeoutMs
import app.stillwater.ai.speech.liveReplyText
import app.stillwater.ai.speech.hasMicrophonePermission
import app.stillwater.ai.speech.runVoiceConversation
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private enum class SpeechAction { DICTATE, CALL, READ }

@Composable
internal fun ChatSpeechControls(
    session: ChatSession,
    busy: Boolean,
    connection: AiConnectionEntity?,
    connections: List<AiConnectionEntity>,
    reply: String?,
    lastPromptId: String?,
    onDictated: (String) -> Unit,
    sendVoiceTurn: (String) -> Job,
    stopTurn: () -> Unit,
    onActiveChanged: (Boolean) -> Unit,
) {
    val c = appContainer()
    val speech by c.aiSettings.speech.collectAsStateWithLifecycle()
    if (speech.input == SpeechBackend.OFF && speech.output == SpeechBackend.OFF) return
    val inputConnection = speech.inputConnectionId?.let { id -> connections.firstOrNull { it.id == id } }
        ?: connection.takeIf { speech.inputConnectionId == null }
    val outputConnection = speech.outputConnectionId?.let { id -> connections.firstOrNull { it.id == id } }
        ?: connection.takeIf { speech.outputConnectionId == null }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var currentAction by remember { mutableStateOf<SpeechAction?>(null) }
    var pending by remember { mutableStateOf<SpeechAction?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val send by rememberUpdatedState(sendVoiceTurn)
    val stop by rememberUpdatedState(stopTurn)
    val dictated by rememberUpdatedState(onDictated)

    fun start(action: SpeechAction) {
        if (currentJob?.isCompleted == false) return
        error = null
        status = when (action) {
            SpeechAction.DICTATE, SpeechAction.CALL -> "Listening…"
            SpeechAction.READ -> "Preparing speech…"
        }
        currentAction = action
        val streaming = busy
        currentJob = scope.launch {
            try {
                c.aiClient.request {
                    when (action) {
                        SpeechAction.READ -> if (streaming) {
                            // Follow the reply that is streaming in now, reading each sentence as it arrives.
                            val prompt = session.messages.first().lastOrNull { it.role == AiRole.USER }?.id
                            val live = liveReplyText(session.messages, prompt) { session.busy.first { !it } }
                            c.aiSpeech.speakStream(live, speech, outputConnection) { status = "Speaking…" }
                        } else if (reply != null) {
                            c.aiSpeech.speak(reply, speech, outputConnection) { status = "Speaking…" }
                        }
                        SpeechAction.DICTATE -> {
                            val words = withTimeoutOrNull(listenTimeoutMs(speech)) {
                                c.aiSpeech.listen(speech, inputConnection) { status = "Transcribing…" }
                            }.orEmpty().trim()
                            if (words.isEmpty()) error = "No speech detected." else dictated(words)
                        }
                        SpeechAction.CALL -> runVoiceConversation(
                            listen = {
                                withTimeoutOrNull(listenTimeoutMs(speech)) {
                                    c.aiSpeech.listen(speech, inputConnection) { status = "Transcribing…" }
                                }.orEmpty()
                            },
                            ask = { words ->
                                val previous = session.messages.first().lastOrNull()?.id
                                val turn = send(words)
                                liveReplyText(session.messages, previous) {
                                    turn.join()
                                    session.error.first()?.let { throw AiProviderException(it) }
                                }
                            },
                            speak = { text, onPlaying -> c.aiSpeech.speakStream(text, speech, outputConnection, onPlaying) },
                            showStatus = { status = it },
                        )
                    }
                }
            } catch (e: CancellationException) {
                if (action == SpeechAction.CALL) stop()
                throw e
            } catch (e: AiProviderException) {
                error = e.message
            } catch (e: AiKeyException) {
                error = e.message
            } catch (_: Exception) {
                error = "Speech couldn't finish. Check your audio settings."
            } finally {
                status = null
                currentAction = null
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pending
        pending = null
        if (granted && action != null) start(action)
        else error = "Allow microphone access to use speech input."
    }
    fun request(action: SpeechAction) {
        if (context.hasMicrophonePermission()) start(action)
        else {
            pending = action
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val active = currentJob
    val activeChanged by rememberUpdatedState(onActiveChanged)
    // Reading aloud leaves the composer free: sending a new message stops the read.
    LaunchedEffect(status != null && currentAction != SpeechAction.READ) { activeChanged(status != null && currentAction != SpeechAction.READ) }
    val prompt by rememberUpdatedState(lastPromptId)
    LaunchedEffect(lastPromptId) {
        if (currentAction == SpeechAction.READ && currentJob?.isActive == true && prompt != null) currentJob?.cancel()
    }
    DisposableEffect(Unit) { onDispose { activeChanged(false) } }
    DisposableEffect(lifecycle, active) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) active?.cancel() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (status != null) {
            Text(status.orEmpty(), color = Sw.TextDim)
            TextButton(onClick = { currentJob?.cancel() }) { Text("Stop speech") }
        } else {
            if (speech.input != SpeechBackend.OFF) {
                SpeechButton(Icons.Rounded.Mic, "Dictate", enabled = !busy) { request(SpeechAction.DICTATE) }
            }
            if (speech.input != SpeechBackend.OFF && speech.output != SpeechBackend.OFF) {
                SpeechButton(Icons.Rounded.GraphicEq, "Voice call", enabled = !busy && connection != null) {
                    request(SpeechAction.CALL)
                }
            }
            if (speech.output != SpeechBackend.OFF && !reply.isNullOrBlank()) {
                SpeechButton(Icons.AutoMirrored.Rounded.VolumeUp, "Read aloud", enabled = true) { start(SpeechAction.READ) }
            }
        }
    }
    error?.let { Text(it, color = Sw.Danger) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeechButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(icon, contentDescription = label)
        }
    }
}
