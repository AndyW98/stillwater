package app.stillwater.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The AI master switch (off by default) and the owner's custom instructions, persisted per device. */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ai", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _customInstructions = MutableStateFlow(prefs.getString("custom_instructions", "").orEmpty())
    val customInstructions: StateFlow<String> = _customInstructions.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        _enabled.value = on
    }

    fun setCustomInstructions(text: String) {
        prefs.edit().putString("custom_instructions", text).apply()
        _customInstructions.value = text
    }
}
