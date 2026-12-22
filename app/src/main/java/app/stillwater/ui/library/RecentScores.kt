package app.stillwater.ui.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The scores last opened from this device's library, newest first (#83). Only file ids, in small preferences: ids of
 * files that were deleted or are no longer scores are skipped by whoever shows them. Playing a concert isn't recorded.
 */
class RecentScores(context: Context) {
    private val prefs = context.getSharedPreferences("recent_scores", Context.MODE_PRIVATE)
    private val _ids = MutableStateFlow(prefs.getString("ids", null).orEmpty().split('\n').filter { it.isNotEmpty() })
    val ids: StateFlow<List<String>> = _ids.asStateFlow()

    fun opened(id: String) {
        val next = (listOf(id) + (_ids.value - id)).take(KEPT)
        prefs.edit().putString("ids", next.joinToString("\n")).apply()
        _ids.value = next
    }

    companion object {
        /** More than are shown, so deleting a few scores doesn't leave the row short. */
        const val KEPT = 40
        const val SHOWN = 12
    }
}
