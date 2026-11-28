package app.stillwater.ai.browser

import android.annotation.SuppressLint
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    /** The running page, or a new one in a fresh profile; null when this WebView can't keep sessions apart. */
    fun start(): BrowserPage? {
        _active.value?.let { return it }
        if (!profiles.supported()) return null
        val name = "$PREFIX${UUID.randomUUID()}"
        profiles.create(name)
        profile = name
        return pageFactory(name).also { page ->
            page.onStopped = { if (_active.value === page) end() }
            page.ownerInControl = { ownerInControl.value }
            _active.value = page
        }
    }

    fun end() {
        val page = _active.value
        _active.value = null
        ownerInControl.value = false
        page?.destroy()
        profile?.let { name -> runCatching { profiles.delete(name) } }
        profile = null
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
