package app.stillwater.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persists the chosen colour theme (per device). */
class ThemeStore(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val _palette = MutableStateFlow(Palettes.byId(prefs.getString(KEY, null)))
    val palette: StateFlow<SwPalette> = _palette.asStateFlow()

    fun select(id: String) {
        val p = Palettes.byId(id)
        prefs.edit().putString(KEY, p.id).apply()
        _palette.value = p
    }

    private companion object { const val KEY = "palette" }
}
