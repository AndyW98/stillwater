package app.stillwater.ai.workspace

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.stillwater.ai.AiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import kotlin.coroutines.resume

@Serializable
internal data class PythonInput(val code: String, val files: Map<String, String>)

@Serializable
internal data class PythonResult(val output: String = "", val files: Map<String, String>? = null, val error: String? = null)

@Serializable
private data class PythonMessage(val result: PythonResult? = null, val request: String? = null)

internal fun interface PythonRunner {
    suspend fun run(input: PythonInput): PythonResult
}

/** Python runs in a dedicated web worker with an in-memory filesystem and a private asset origin. */
internal class WebViewPythonRunner(private val context: Context, private val settings: AiSettings) : PythonRunner {
    private val http = SandboxHttp(allowed = { settings.sandboxNetworkAllowed })

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun run(input: PythonInput): PythonResult = withContext(Dispatchers.Main.immediate) {
        if (!settings.sandboxActive) return@withContext PythonResult(error = "The Python sandbox is off.")
        val online = settings.sandboxNetworkAllowed
        val ready = CompletableDeferred<Unit>()
        val web = WebView(context)
        val run = coroutineContext.job
        val watch = launch {
            settings.awaitSandboxRevocation(online)
            run.cancel(CancellationException("Sandbox access revoked"))
        }
        try {
            web.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
            }
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) {
                    if (url == "$ORIGIN/index.html") ready.complete(Unit)
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val url = request.url
                    val path = url.encodedPath?.removePrefix("/") ?: return blocked()
                    if (request.method != "GET" || url.scheme != "https" || url.encodedAuthority != HOST ||
                        url.encodedQuery != null || path !in assets
                    ) return blocked()
                    return try {
                        WebResourceResponse(
                            assets.getValue(path), null, 200, "OK", mapOf(
                                "Content-Security-Policy" to CSP,
                                "X-Content-Type-Options" to "nosniff",
                                "Cache-Control" to "no-store",
                            ), context.assets.open("assistant-sandbox/$path"),
                        )
                    } catch (_: FileNotFoundException) {
                        blocked()
                    }
                }
            }
            web.loadUrl("$ORIGIN/index.html")
            withTimeoutOrNull(22_000) {
                ready.await()
                val inputJson = Json.encodeToString(input)
                web.evaluate("window.stillwaterRun($inputJson, $online)")
                var finished: PythonResult? = null
                while (finished == null) {
                    delay(125)
                    val raw = web.evaluate("JSON.stringify(window.stillwaterMessage)")
                    val decoded = Json.decodeFromString<String?>(raw) ?: continue
                    val message = Json.decodeFromString<PythonMessage?>(decoded) ?: continue
                    finished = message.result
                    message.request?.let { payload ->
                        val reply = networkReply(payload, online)
                        web.evaluate("window.stillwaterHttpResult(${Json.encodeToString(reply)})")
                    }
                }
                finished
            } ?: PythonResult(error = "Python execution timed out.")
        } finally {
            watch.cancel()
            web.stopLoading()
            web.destroy()
        }
    }

    private suspend fun networkReply(payload: String, online: Boolean): SandboxHttpResult {
        if (!online || !settings.sandboxNetworkAllowed) {
            return SandboxHttpResult(error = "Sandbox network access is off.")
        }
        val request = payload.takeIf { it.toByteArray().size <= 64 * 1024 }
            ?.let { runCatching { Json.decodeFromString<SandboxHttpRequest>(it) }.getOrNull() }
            ?: return SandboxHttpResult(error = "Invalid HTTP request or request exceeds 64 KiB.")
        return http.request(request)
    }

    private suspend fun WebView.evaluate(source: String): String = suspendCancellableCoroutine { result ->
        evaluateJavascript(source) { if (result.isActive) result.resume(it ?: "null") }
    }

    private fun blocked() = WebResourceResponse(
        "text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()),
    )

    private companion object {
        const val HOST = "stillwater-python.invalid"
        const val ORIGIN = "https://$HOST"
        const val CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'"
        val assets = mapOf(
            "index.html" to "text/html", "control.js" to "text/javascript", "worker.mjs" to "text/javascript",
            "runtime/pyodide.mjs" to "text/javascript", "runtime/pyodide.asm.mjs" to "text/javascript",
            "runtime/pyodide.asm.wasm" to "application/wasm", "runtime/python_stdlib.zip" to "application/zip",
            "runtime/pyodide-lock.json" to "application/json",
        )
    }
}
