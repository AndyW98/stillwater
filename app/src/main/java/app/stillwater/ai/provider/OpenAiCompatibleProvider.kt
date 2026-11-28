package app.stillwater.ai.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Talks to any server that follows the OpenAI Chat Completions API. [apiKey] is read per request. */
class OpenAiCompatibleProvider(
    http: OkHttpClient,
    baseUrl: String,
    private val apiKey: () -> String?,
) : AiProvider {
    private val base = baseUrl.trimEnd('/')
    private val client = http.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun request(path: String) = Request.Builder().url("$base/$path").apply {
        apiKey()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
    }

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request("models").get().build()).execute().use { r ->
                if (!r.isSuccessful) throw AiProviderException(errorText(r.code, modelCall = false))
                try {
                    parseModelIds(r.body.string())
                } catch (_: Exception) {
                    throw AiProviderException("The server returned an unexpected answer")
                }
            }
        } catch (e: AiProviderException) {
            throw e
        } catch (e: IOException) {
            throw AiProviderException(UNREACHABLE)
        }
    }

    override fun chat(request: AiRequest): Flow<AiEvent> = callbackFlow {
        val body = request.toJson().toRequestBody("application/json".toMediaType())
        val req = request("chat/completions").post(body).header("Accept", "text/event-stream").build()
        val tools = ToolCallAssembler()
        var finished = false

        fun finish(failure: String? = null) {
            if (finished) return
            finished = true
            if (failure != null) {
                trySend(AiEvent.Failed(failure))
            } else {
                tools.build().takeIf { it.isNotEmpty() }?.let { trySend(AiEvent.ToolCalls(it)) }
                trySend(AiEvent.Done)
            }
            close()
        }

        val source = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (finished) return
                if (data.trim() == "[DONE]") {
                    finish()
                    eventSource.cancel()
                    return
                }
                val chunk = try {
                    parseChunk(data)
                } catch (_: Exception) {
                    return // ignore keep-alives and other non-JSON lines
                }
                chunk.error?.let { finish(it); eventSource.cancel(); return }
                chunk.text?.takeIf { it.isNotEmpty() }?.let { trySend(AiEvent.Text(it)) }
                chunk.toolDeltas.forEach(tools::add)
            }

            override fun onClosed(eventSource: EventSource) = finish()

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                finish(if (response != null && response.code >= 400) errorText(response.code, modelCall = true) else UNREACHABLE)
            }
        })
        awaitClose { source.cancel() }
    }.buffer(Channel.UNLIMITED) // never drop deltas or the terminal event for a slow collector

    private fun errorText(code: Int, modelCall: Boolean) = when {
        code == 401 || code == 403 -> "The server rejected the API key"
        code == 404 && modelCall -> "The server doesn't have this model"
        else -> "The server returned an error ($code)"
    }

    private companion object {
        const val UNREACHABLE = "Couldn't reach the server"
    }
}
