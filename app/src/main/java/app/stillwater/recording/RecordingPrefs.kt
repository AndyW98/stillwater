package app.stillwater.recording

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Remembers the quality and input the player chose for recording. */
class RecordingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("recording", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        RecordingChoice(
            quality = RecordingQuality.entries.firstOrNull { it.name == prefs.getString("quality", null) } ?: RecordingQuality.HIGH,
            inputKey = prefs.getString("input", null),
        ),
    )
    val value: StateFlow<RecordingChoice> = state.asStateFlow()

    fun update(change: (RecordingChoice) -> RecordingChoice) {
        val n = change(state.value)
        prefs.edit().putString("quality", n.quality.name).putString("input", n.inputKey).apply()
        state.value = n
    }
}
