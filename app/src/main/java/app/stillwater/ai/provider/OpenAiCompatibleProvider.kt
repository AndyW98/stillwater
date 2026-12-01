package app.stillwater.ai.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Talks to any server that follows the OpenAI Chat Completions API. [apiKey] is read per request. */
class OpenAiCompatibleProvider(
    http: OkHttpClient,
    baseUrl: String,
    private val apiKey: () -> String?,
) : AiProvider {
    private val base = baseUrl.trimEnd('/')
    private val client = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun request(path: String) = Request.Builder().url("$base/$path").apply {
        apiKey()?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
    }

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val call = client.newCall(request("models").get().build())
        suspendCancellableCoroutine { result ->
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    result.resumeWithException(AiProviderException(UNREACHABLE))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val models = response.use {
                            if (!it.isSuccessful) throw AiProviderException(errorText(it.code, modelCall = false))
                            val body = it.body.string()
                            try {
                                parseModelIds(body)
                            } catch (_: IllegalArgumentException) {
                                throw AiProviderException("The server returned an unexpected answer")
                            }
                        }
                        result.resume(models)
                    } catch (error: AiProviderException) {
                        result.resumeWithException(error)
                    } catch (_: IOException) {
                        result.resumeWithException(AiProviderException(UNREACHABLE))
                    }
                }
            })
        }
    }

    override fun chat(request: AiRequest): Flow<AiEvent> = callbackFlow {
        val body = request.toJson().toRequestBody("application/json".toMediaType())
        val req = request("chat/completions").post(body).header("Accept", "text/event-stream").build()
        val tools = ToolCallAssembler()
        var finished = false
        var opened = false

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

        coroutineContext.ensureActive()
        val source = EventSources.createFactory(client).newEventSource(req, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) { opened = true }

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
                if (chunk.hasError) {
                    finish("The server returned an error while replying")
                    eventSource.cancel()
                    return
                }
                chunk.text?.takeIf { it.isNotEmpty() }?.let { trySend(AiEvent.Text(it)) }
                chunk.inputTokens?.let { trySend(AiEvent.InputUsage(it)) }
                chunk.toolDeltas.forEach(tools::add)
            }

            override fun onClosed(eventSource: EventSource) = finish()

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                finish(when {
                    response == null -> UNREACHABLE
                    !response.isSuccessful -> errorText(response.code, modelCall = true)
                    opened -> "The connection closed during the reply"
                    else -> "The server did not return a chat stream"
                })
            }
        })
        awaitClose { source.cancel() }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO) // preserve all deltas for slow collectors

    private fun errorText(code: Int, modelCall: Boolean) = when {
        code == 401 || code == 403 -> "The server rejected the API key"
        code == 402 -> "Your account with this provider needs credit. Add credit on the provider's website, then try again"
        code == 429 -> "The provider is limiting requests, or your free allowance is used up. Wait a bit, or add credit"
        code == 404 && modelCall -> "The server doesn't have this model"
        else -> "The server returned an error ($code)"
    }

    private companion object {
        const val UNREACHABLE = "Couldn't reach the server"
    }
}
