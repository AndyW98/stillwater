package app.stillwater.ui.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The Settings page the owner looked at last, so Settings opens where they left it. */
class SettingsPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("settings_ui", Context.MODE_PRIVATE)
    private val _lastPage = MutableStateFlow(SettingsPage.fromName(prefs.getString(KEY, null)))
    val lastPage: StateFlow<SettingsPage> = _lastPage.asStateFlow()

    fun setLastPage(page: SettingsPage) {
        prefs.edit().putString(KEY, page.name).apply()
        _lastPage.value = page
    }

    private companion object { const val KEY = "last_page" }
}
