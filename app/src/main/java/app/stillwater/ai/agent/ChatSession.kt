package app.stillwater.ai.agent

import app.stillwater.ai.AiClient
import app.stillwater.ai.AiKeyException
import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiMessageEntity
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiMessage
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.provider.AiToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

data class PendingApproval(val action: AiAction, val argumentsJson: String)

@Serializable
internal data class MessageDetails(
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val attachedPage: Int? = null,
) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(value: String?): MessageDetails =
            value?.let { runCatching { Json.decodeFromString<MessageDetails>(it) }.getOrNull() } ?: MessageDetails()
    }
}

/** One active reply per chat. Its scope outlives the panel and owns Stop and approval decisions. */
class ChatSession(
    private val chatId: String,
    private val dao: AiDao,
    private val agent: AiAgent,
    private val client: AiClient,
    private val scope: CoroutineScope,
) {
    val messages = dao.observeMessages(chatId)
    private val _pendingApproval = MutableStateFlow<PendingApproval?>(null)
    val pendingApproval = _pendingApproval.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val editing = Mutex()
    private var response: Job? = null
    private var decision: CompletableDeferred<Decision>? = null

    suspend fun restore() {
        client.request { editing.withLock { dao.stopDrafts(chatId, STREAMING) } }
    }

    fun send(
        text: String,
        images: List<ByteArray> = emptyList(),
        attachedPage: Int? = null,
        systemMessage: String = "",
    ): Job? {
        if (!client.enabled || response?.isCompleted == false || (text.isBlank() && images.isEmpty())) return null
        _error.value = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            client.request { editing.withLock { reply(text, images, attachedPage, systemMessage) } }
        }
        response = job
        _busy.value = true
        job.invokeOnCompletion { if (response === job) _busy.value = false }
        job.start()
        return job
    }

    fun stop() { response?.cancel() }

    fun resolve(value: Decision) { decision?.complete(value) }

    private suspend fun reply(text: String, images: List<ByteArray>, page: Int?, system: String) {
        var draft: AiMessageEntity? = null
        var completed = false
        try {
            val chat = dao.getChat(chatId) ?: return
            val connection = chat.connectionId?.let { dao.getConnection(it) } ?: dao.getDefaultConnection()
            if (connection == null) {
                _error.value = "Add a connection in Settings → AI."
                return
            }
            val provider = client.provider(connection) ?: return
            if (images.isNotEmpty() && !connection.canSeeImages) {
                _error.value = "This connection can't see images."
                return
            }
            dao.stopDrafts(chatId, STREAMING)
            val previous = messages.first()
            val at = maxOf(System.currentTimeMillis(), previous.lastOrNull()?.createdAt ?: 0L)
            val title = if (previous.isEmpty()) text.trim().lineSequence().first().take(60).ifBlank { "PDF page" } else chat.title
            val user = message(AiRole.USER, text, page?.let { MessageDetails(attachedPage = it).encode() }, at)
            val initialDraft = message(AiRole.ASSISTANT, "", STREAMING, at)
            draft = initialDraft
            dao.insertMessages(listOf(user, initialDraft))
            dao.renameChat(chatId, title, at)
            val history = buildList {
                if (system.isNotBlank()) add(AiMessage(AiRole.SYSTEM, system))
                previous.mapTo(this) { it.toProviderMessage() }
                add(AiMessage(AiRole.USER, text, images))
            }
            agent.run(provider, connection.model, history, connection.canUseTools, ::ask).collect { event ->
                val current = checkNotNull(draft)
                when (event) {
                    is AgentEvent.Text -> {
                        val next = current.copy(content = current.content + event.delta)
                        dao.updateMessageContent(next.id, next.content)
                        draft = next
                    }
                    is AgentEvent.ToolRound -> {
                        val next = message(AiRole.ASSISTANT, "", STREAMING, at)
                        dao.recordToolRound(
                            current.copy(toolCallJson = MessageDetails(toolCalls = event.calls).encode()),
                            event.results.map { message(AiRole.TOOL, it.text, MessageDetails(toolCallId = it.toolCallId).encode(), at) },
                            next,
                        )
                        draft = next
                    }
                    is AgentEvent.Failed -> _error.value = event.message
                    AgentEvent.Done -> completed = true
                    is AgentEvent.ActionStarted, is AgentEvent.ActionResult, is AgentEvent.NeedsApproval -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiKeyException) {
            _error.value = e.message
        } catch (e: AiProviderException) {
            _error.value = e.message
        } catch (_: IllegalArgumentException) {
            _error.value = "Check the server URL and API key in Settings."
        } finally {
            draft?.let { last ->
                withContext(NonCancellable) {
                    when {
                        !completed -> dao.stopDrafts(chatId, STREAMING)
                        last.content.isBlank() -> dao.deleteMessage(last.id)
                        else -> dao.updateMessage(last.copy(toolCallJson = null))
                    }
                }
            }
        }
    }

    private suspend fun ask(action: AiAction, arguments: String): Decision {
        val reply = CompletableDeferred<Decision>()
        decision = reply
        _pendingApproval.value = PendingApproval(action, arguments)
        return try {
            reply.await()
        } finally {
            _pendingApproval.value = null
            decision = null
        }
    }

    private fun message(role: AiRole, content: String, details: String?, at: Long) =
        AiMessageEntity(UUID.randomUUID().toString(), chatId, role, content, details, at)

    private fun AiMessageEntity.toProviderMessage(): AiMessage {
        val details = MessageDetails.decode(toolCallJson)
        return AiMessage(
            role, content, toolCalls = details.toolCalls, toolCallId = details.toolCallId,
        )
    }

    companion object {
        internal const val STREAMING = "streaming"
    }
}
