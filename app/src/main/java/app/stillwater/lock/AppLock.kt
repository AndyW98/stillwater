package app.stillwater.lock

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LockTimeout(val label: String, val millis: Long) {
    IMMEDIATELY("Immediately", 0), ONE_MINUTE("After 1 minute", 60_000), FIVE_MINUTES("After 5 minutes", 300_000)
}

data class LockPrefs(
    val enabled: Boolean = false,
    val timeout: LockTimeout = LockTimeout.IMMEDIATELY,
    /** Blank the app in the recent-apps switcher (also blocks screenshots). */
    val hideInRecents: Boolean = false,
)

/**
 * App lock state. Unlocking uses the device's own biometrics/screen lock (no PIN is stored here).
 * The policy is pure and clock-driven so it can be unit-tested. The default clock is monotonic
 * (`elapsedRealtime`, includes deep sleep) so wall-clock changes can't defeat the timeout.
 */
class AppLock(context: Context, private val clock: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private val prefs = context.getSharedPreferences("lock", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(
        LockPrefs(
            enabled = prefs.getBoolean("enabled", false),
            timeout = runCatching { LockTimeout.valueOf(prefs.getString("timeout", "")!!) }.getOrDefault(LockTimeout.IMMEDIATELY),
            hideInRecents = prefs.getBoolean("hide", false),
        ),
    )
    val settings: StateFlow<LockPrefs> = _prefs.asStateFlow()

    private val _locked = MutableStateFlow(_prefs.value.enabled)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var leftAt: Long? = null

    fun update(change: (LockPrefs) -> LockPrefs) {
        val n = change(_prefs.value)
        prefs.edit().putBoolean("enabled", n.enabled).putString("timeout", n.timeout.name).putBoolean("hide", n.hideInRecents).apply()
        _prefs.value = n
        if (!n.enabled) _locked.value = false
    }

    /** The app went to the background. */
    fun onBackground() { leftAt = clock() }

    /** The app came back: lock if enabled and away longer than the timeout. */
    fun onForeground() {
        val p = _prefs.value
        // A negative time away (clock went backwards) can't be trusted: treat it as "long enough".
        val away = leftAt?.let { (clock() - it).takeIf { d -> d >= 0 } ?: Long.MAX_VALUE }
        if (p.enabled && away != null && away >= p.timeout.millis) _locked.value = true
        leftAt = null
    }

    fun unlocked() { _locked.value = false }
}
