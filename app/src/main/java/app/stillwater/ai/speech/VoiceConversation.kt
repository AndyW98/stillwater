package app.stillwater.ai.speech

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What a voice conversation is doing now; [label] is what the chat shows. */
enum class VoicePhase(val label: String) {
    IDLE(""),
    LISTENING("Listening…"),
    TRANSCRIBING("Transcribing…"),
    THINKING("Thinking…"),
    SPEAKING("Speaking…"),
    WAITING_FOR_APPROVAL("Waiting for your approval…"),
}

/**
 * A hands-free conversation with the assistant: listen → send → speak the reply while it streams → listen again,
 * until the caller cancels [run]. It works with any speech backends and connection, so with on-device speech and
 * the on-device chat it needs no network.
 *
 * - Push to talk: listening ends on its own after a pause, or at once with [finishTalking].
 * - [interrupt] (barge-in) stops the reply being spoken or written and listens again.
 * - While an action waits for approval the microphone stays off; the approval is never skipped.
 * - Turning AI off ends the conversation with an [AiProviderException].
 */
class VoiceConversation(
    private val listen: suspend (onTranscribing: () -> Unit) -> String,
    private val finishListening: () -> Unit,
    private val ask: suspend (String) -> Flow<String>,
    private val speak: suspend (reply: Flow<String>, onPlaying: () -> Unit) -> Unit,
    private val stopReply: () -> Unit,
    private val aiEnabled: Flow<Boolean>,
    private val approvalPending: Flow<Boolean>,
) {
    private val _phase = MutableStateFlow(VoicePhase.IDLE)
    val phase: StateFlow<VoicePhase> = _phase.asStateFlow()

    @Volatile private var turn: Job? = null

    /** Runs until cancelled (or AI is turned off, or a turn fails). */
    suspend fun run() {
        try {
            coroutineScope {
                val off = launch {
                    aiEnabled.first { !it }
                    throw AiProviderException("AI is off.")
                }
                try {
                    converse()
                } finally {
                    off.cancel()
                }
            }
        } finally {
            turn = null
            _phase.value = VoicePhase.IDLE
        }
    }

    /** Push to talk: stop listening now and send what was said. */
    fun finishTalking() {
        if (_phase.value == VoicePhase.LISTENING) finishListening()
    }

    /** Barge-in: stop the reply (speech and generation) and listen again. */
    fun interrupt() {
        val current = turn ?: return
        if (current.isActive) {
            current.cancel()
            stopReply()
        }
    }

    private suspend fun converse() = coroutineScope {
        while (true) {
            if (approvalPending.first()) {
                _phase.value = VoicePhase.WAITING_FOR_APPROVAL
                approvalPending.first { !it }
            }
            _phase.value = VoicePhase.LISTENING
            val words = listen { _phase.value = VoicePhase.TRANSCRIBING }.trim()
            ensureActive()
            if (words.isEmpty()) {
                delay(350)
                continue
            }
            var replyPhase = VoicePhase.THINKING
            _phase.value = replyPhase
            coroutineScope {
                val reply = launch {
                    speak(ask(words)) {
                        replyPhase = VoicePhase.SPEAKING
                        if (_phase.value != VoicePhase.WAITING_FOR_APPROVAL) _phase.value = replyPhase
                    }
                }
                turn = reply
                val approvals = launch {
                    approvalPending.collect { pending ->
                        _phase.value = if (pending) VoicePhase.WAITING_FOR_APPROVAL else replyPhase
                    }
                }
                reply.join()
                approvals.cancel()
                turn = null
            }
        }
    }
}
