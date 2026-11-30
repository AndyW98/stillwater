package app.stillwater.ai.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.IOException

internal const val LOCAL_CONTEXT_TOKENS = 4_096

internal interface LocalTextEngine : AutoCloseable {
    fun generate(request: AiRequest, emit: (AiEvent) -> Unit)
    fun stop()
}

/** Text and approved local library actions use the same chat and approvals pipeline as server models. */
internal class LocalModelProvider(
    private val modelName: () -> String,
    private val open: () -> LocalTextEngine,
    private val session: Mutex,
) : AiProvider {
    override suspend fun listModels(): List<String> = listOf(modelName())

    override fun allowsTool(name: String): Boolean = name == "search_library" || name == "open_library_file"

    override fun chat(request: AiRequest) = channelFlow {
        if (request.messages.any { it.images.isNotEmpty() }) {
            send(AiEvent.Failed("On-device chat supports text. Remove the images and try again."))
            return@channelFlow
        }
        var opened: LocalTextEngine? = null
        session.lock()
        try {
            withContext(Dispatchers.IO) { opened = open() }
            val engine = checkNotNull(opened)
            coroutineScope {
                val work = launch(Dispatchers.Default) {
                    val localRequest = AiRequest(request.model, request.messages, request.tools.filter { allowsTool(it.name) })
                    engine.generate(localRequest) { event ->
                        val safeEvent = when (event) {
                            is AiEvent.ToolCalls -> AiEvent.ToolCalls(event.calls.filter { allowsTool(it.name) })
                            else -> event
                        }
                        trySendBlocking(safeEvent)
                    }
                }
                try {
                    work.join()
                } catch (e: CancellationException) {
                    engine.stop()
                    throw e
                }
            }
            send(AiEvent.Done)
        } catch (e: IOException) {
            send(AiEvent.Failed(e.message ?: "The on-device model couldn't reply."))
        } finally {
            try {
                opened?.let { engine -> withContext(NonCancellable + Dispatchers.IO) { engine.close() } }
            } finally {
                session.unlock()
            }
        }
    }
}
