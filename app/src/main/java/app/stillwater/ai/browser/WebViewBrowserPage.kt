package app.stillwater.ai.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * The assistant's page: a WebView in its own [profileName] (create the profile first). [view] is
 * built on a [MutableContextWrapper] so the UI can swap in the activity while it shows the page.
 */
class WebViewBrowserPage(context: Context, profileName: String) : BrowserPage {
    val view: WebView = WebView(MutableContextWrapper(context))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<PageState?>(null)
    override val state: StateFlow<PageState?> = _state.asStateFlow()
    override var navigationGate: suspend (host: String) -> Boolean = { false }

    private val assets = context.applicationContext.assets
    private val pageScript by lazy { assets.open("assistant-browser/page.js").use { it.readBytes().decodeToString() } }
    private val readabilityScript by lazy { assets.open("assistant-browser/Readability.js").use { it.readBytes().decodeToString() } }

    private val started = MutableStateFlow(0)
    private val finished = MutableStateFlow(0)
    /** The host this page has been allowed onto; leaving it asks [navigationGate]. */
    private var allowedHost: String? = null
    private var download: String? = null

    init {
        // Never fall back to the shared cookie store. setProfile must come before anything else touches the view.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(view, profileName)
            WebViewCompat.getProfile(view).cookieManager.setAcceptThirdPartyCookies(view, false)
        } else {
            view.destroy()
            throw IllegalStateException("Browser use needs a newer Android System WebView")
        }
        configure()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            // window.open loads in this view.
            setSupportMultipleWindows(false)
        }
        view.setDownloadListener { url, _, _, _, _ ->
            download = url
            finished.value++
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
                callback.invoke(origin, false, false)
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<android.net.Uri>>, params: FileChooserParams): Boolean {
                callback.onReceiveValue(null)
                return true
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val scheme = request.url.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") return true
                val url = request.url.toString()
                val host = SiteRules.normalizeHost(url) ?: return true
                if (host == allowedHost) return false
                gateThenLoad(host, url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                started.value++
                // Backstop for loads the check above never sees (form posts, history).
                val host = SiteRules.normalizeHost(url) ?: return
                if (host == allowedHost) return
                view.stopLoading()
                gateThenLoad(host, url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                finished.value++
                scope.launch { runCatching { snapshot() } }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                _state.value = null
                finished.value++
                return true
            }
        }
    }

    private fun gateThenLoad(host: String, url: String) {
        scope.launch {
            if (runCatching { navigationGate(host) }.getOrDefault(false)) {
                allowedHost = host
                view.loadUrl(url)
            } else {
                finished.value++  // wake whoever waits for this load
            }
        }
    }

    override suspend fun open(url: String): PageState = onMain {
        allowedHost = SiteRules.normalizeHost(url)
        load(expectNavigation = true) { view.loadUrl(url) }
    }

    override suspend fun navigate(direction: String): PageState = onMain {
        when (direction) {
            "reload" -> load(expectNavigation = true) { view.reload() }
            "back", "forward" -> {
                val list = view.copyBackForwardList()
                val index = list.currentIndex + if (direction == "back") -1 else 1
                if (index !in 0 until list.size) return@onMain snapshot()
                val host = SiteRules.normalizeHost(list.getItemAtIndex(index).url)
                if (host != null && host != allowedHost) {
                    if (!navigationGate(host)) return@onMain snapshot()
                    allowedHost = host
                }
                load(expectNavigation = true) { if (direction == "back") view.goBack() else view.goForward() }
            }
            else -> throw IllegalArgumentException("direction must be back, forward or reload")
        }
    }

    override suspend fun readText(find: String?): String = onMain {
        val raw = view.evaluate(
            readabilityScript + "\n;(function () { try { var a = new Readability(document.cloneNode(true)).parse();" +
                " if (a && a.textContent && a.textContent.trim()) return (a.title ? a.title + '\\n\\n' : '') + a.textContent; } catch (e) {}" +
                " return document.body ? document.body.innerText : ''; })()",
        )
        val text = runCatching { Json.decodeFromString<String?>(raw) }.getOrNull().orEmpty()
            .replace(Regex("[ \\t\\u00a0]+"), " ").replace(Regex("\\s*\\n\\s*\\n\\s*"), "\n\n").trim()
        PageModel.excerpt(text, find)
    }

    override suspend fun click(id: Int): PageState = act(id, "click($id)")

    override suspend fun type(id: Int, text: String, submit: Boolean): PageState =
        act(id, "type($id, ${Json.encodeToString(text)}, $submit)")

    override suspend fun scroll(up: Boolean): PageState = onMain {
        view.evaluate("$pageScript\n;window.__stillwater.scroll($up)")
        delay(SETTLE_MS)
        snapshot()
    }

    override suspend fun screenshot(): ByteArray? {
        val full = onMain {
            if (view.width == 0 || view.height == 0) return@onMain null
            createBitmap(view.width, view.height).also { view.draw(Canvas(it)) }
        } ?: return null
        return withContext(Dispatchers.Default) { jpeg(full) }
    }

    @androidx.annotation.WorkerThread
    private fun jpeg(full: Bitmap): ByteArray {
        val scale = minOf(1f, MAX_SHOT_PX.toFloat() / maxOf(full.width, full.height))
        val shot = if (scale < 1f) full.scale((full.width * scale).toInt(), (full.height * scale).toInt()) else full
        ByteArrayOutputStream().use { out ->
            shot.compress(Bitmap.CompressFormat.JPEG, 70, out)
            if (shot !== full) shot.recycle()
            full.recycle()
            return out.toByteArray()
        }
    }

    override fun destroy() {
        scope.cancel()
        _state.value = null
        view.stopLoading()
        view.destroy()
    }

    private suspend fun act(id: Int, call: String): PageState = onMain {
        if (_state.value?.elements?.none { it.id == id } != false) throw StaleElementException()
        lateinit var outcome: String
        val page = load(expectNavigation = false) {
            outcome = runCatching { Json.decodeFromString<String>(view.evaluate("$pageScript\n;window.__stillwater.$call")) }.getOrDefault("stale")
        }
        when (outcome) {
            "stale" -> throw StaleElementException()
            "owner" -> throw IllegalStateException(NEEDS_OWNER)
        }
        page
    }

    /** Runs [action], waits for the navigation it starts (if any), then reads the page. */
    private suspend fun load(expectNavigation: Boolean, action: suspend () -> Unit): PageState {
        download = null
        val startedBefore = started.value
        val finishedBefore = finished.value
        action()
        delay(SETTLE_MS)
        if (expectNavigation || started.value > startedBefore) {
            withTimeoutOrNull(LOAD_TIMEOUT_MS) { finished.first { it > finishedBefore } }
        }
        return snapshot()
    }

    private suspend fun snapshot(): PageState {
        val raw = view.evaluate("$pageScript\n;window.__stillwater.snapshot()")
        val s = runCatching { json.decodeFromString<Snapshot>(raw) }.getOrNull() ?: Snapshot(view.url.orEmpty(), view.title.orEmpty())
        return PageState(s.url, s.title, s.elements, PageModel.isChallenge(s.title, s.frames + s.url), download)
            .also { _state.value = it }
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

    private suspend fun WebView.evaluate(source: String): String = suspendCancellableCoroutine { result ->
        evaluateJavascript(source) { if (result.isActive) result.resume(it ?: "null") }
    }

    @Serializable
    private data class Snapshot(
        val url: String = "",
        val title: String = "",
        val frames: List<String> = emptyList(),
        val elements: List<PageElement> = emptyList(),
    )

    private companion object {
        const val SETTLE_MS = 500L
        const val LOAD_TIMEOUT_MS = 20_000L
        const val MAX_SHOT_PX = 1280
        const val NEEDS_OWNER = "This needs you — tap Take over."
        val json = Json { ignoreUnknownKeys = true }
    }
}
