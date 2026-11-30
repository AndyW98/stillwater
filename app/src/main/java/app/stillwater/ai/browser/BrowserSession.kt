package app.stillwater.ai.browser

import android.annotation.SuppressLint
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** WebView profiles: separate cookies, storage and cache per name. */
interface WebProfiles {
    fun supported(): Boolean
    fun create(name: String)
    fun delete(name: String)
    fun names(): List<String>
}

/** [ProfileStore] needs the main thread and a WebView with `MULTI_PROFILE`: [BrowserSession] checks [supported] first. */
@SuppressLint("RequiresFeature")
class AndroidWebProfiles : WebProfiles {
    override fun supported() = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)
    override fun create(name: String) { ProfileStore.getInstance().getOrCreateProfile(name) }
    override fun delete(name: String) { ProfileStore.getInstance().deleteProfile(name) }
    override fun names(): List<String> = ProfileStore.getInstance().allProfileNames
}

/**
 * The assistant's browser: at most one page, in a profile of its own that starts signed out and is
 * deleted when the session ends. Call from the main thread.
 */
class BrowserSession(private val profiles: WebProfiles, private val pageFactory: (profileName: String) -> BrowserPage) {
    private val _active = MutableStateFlow<BrowserPage?>(null)
    val active: StateFlow<BrowserPage?> = _active.asStateFlow()
    val ownerInControl = MutableStateFlow(false)
    private var profile: String? = null
    private val requests = MutableStateFlow(0L)
    val visibilityRequests = requests.asStateFlow()
    private val visible = MutableStateFlow<Long?>(null)

    fun supported(): Boolean = profiles.supported()

    fun present(request: Long) { if (request == requests.value) visible.value = request }

    fun hide() { visible.value = null }

    fun takeOver() {
        if (!ownerInControl.value && _active.value != null) {
            ownerInControl.value = true
            _active.value?.ownerTookOver()
        }
    }

    fun handBack() { ownerInControl.value = false }

    /** Wait for a visible viewport before an assistant action can touch the WebView. */
    suspend fun reveal(page: BrowserPage): Boolean {
        val request = requests.value + 1
        requests.value = request
        return withTimeoutOrNull(3_000) {
            combine(visible, active) { shown, running ->
                when {
                    running !== page -> false
                    shown == request -> true
                    else -> null
                }
            }.first { it != null }
        } == true
    }

    /** The running page, or a new one in a fresh profile; null when this WebView can't keep sessions apart. */
    fun start(): BrowserPage? {
        _active.value?.let { return it }
        if (!supported()) return null
        sweepLeftovers()
        val name = "$PREFIX${UUID.randomUUID()}"
        profiles.create(name)
        val page = try {
            pageFactory(name)
        } catch (e: RuntimeException) {
            runCatching { profiles.delete(name) }
            throw e
        }
        profile = name
        return page.also {
            page.onStopped = { if (_active.value === page) end() }
            page.ownerInControl = { ownerInControl.value }
            page.assistantVisible = { visible.value != null && _active.value === page }
            _active.value = page
        }
    }

    /** The owner opening the browser: a new session starts at [homePage] with the owner in control. */
    fun startForOwner(homePage: String): BrowserPage? {
        val fresh = _active.value == null
        val page = start() ?: return null
        takeOver()
        if (fresh) page.ownerOpen(homePage)
        return page
    }

    fun end() {
        hide()
        val page = _active.value
        _active.value = null
        ownerInControl.value = false
        val name = profile
        profile = null
        try {
            page?.destroy()
        } finally {
            name?.let { runCatching { profiles.delete(it) } }
        }
    }

    /** Deletes profiles left by sessions that never ended (the process was killed). */
    fun sweepLeftovers() {
        if (!profiles.supported()) return
        profiles.names().filter { it.startsWith(PREFIX) && it != profile }.forEach { runCatching { profiles.delete(it) } }
    }

    private companion object {
        const val PREFIX = "assistant-"
    }
}
