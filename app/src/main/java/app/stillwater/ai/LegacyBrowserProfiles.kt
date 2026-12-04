package app.stillwater.ai

import android.annotation.SuppressLint
import android.content.Context
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature

/**
 * The retired assistant browser (#88) kept each session in a WebView profile named `assistant-…` and
 * deleted it when the session ended. A session the process never ended (killed mid-browse) left its
 * cookies and site data behind. This deletes those profiles once after upgrading; nothing else in
 * the app uses named WebView profiles.
 */
class LegacyBrowserProfiles(
    context: Context,
    private val store: Store = AndroidStore(),
) {
    /** The WebView profile store; [names] and [delete] need the main thread. */
    interface Store {
        fun supported(): Boolean
        fun names(): List<String>
        fun delete(name: String)
    }

    private val prefs = context.getSharedPreferences("legacy_browser", Context.MODE_PRIVATE)

    /** Main thread. Runs once per install; later calls return straight away. */
    fun sweepOnce() {
        if (prefs.getBoolean(KEY_DONE, false)) return
        if (runCatching { store.supported() }.getOrDefault(false)) {
            runCatching { store.names() }.getOrDefault(emptyList())
                .filter { it.startsWith(PREFIX) }
                .forEach { runCatching { store.delete(it) } }
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    @SuppressLint("RequiresFeature")
    private class AndroidStore : Store {
        override fun supported() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        override fun names(): List<String> = ProfileStore.getInstance().allProfileNames
        override fun delete(name: String) { ProfileStore.getInstance().deleteProfile(name) }
    }

    internal companion object {
        const val PREFIX = "assistant-"
        const val KEY_DONE = "profiles_swept"
    }
}
