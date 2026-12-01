package app.stillwater.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerPrefs(
    /** When a video ends, play the next one from the list it was opened from. */
    val autoplayNext: Boolean = true,
    /** Keep playing in a small window when leaving the app mid-video. */
    val pictureInPicture: Boolean = true,
    /** Last chosen playback speed, reused for the next video. */
    val speed: Float = 1f,
    /** Double-tap skip distance. */
    val seekSeconds: Int = 10,
    /** Page-turn pedal or keyboard mounted reversed: swap next and previous. */
    val swapPageTurn: Boolean = false,
)

class PlaybackPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)
    private val _value = MutableStateFlow(
        PlayerPrefs(
            autoplayNext = prefs.getBoolean("autoplay", true),
            pictureInPicture = prefs.getBoolean("pip", true),
            speed = prefs.getFloat("speed", 1f).coerceIn(0.25f, 4f),
            seekSeconds = prefs.getInt("seek", 10).coerceIn(5, 60),
            swapPageTurn = prefs.getBoolean("swap_page_turn", false),
        ),
    )
    val value: StateFlow<PlayerPrefs> = _value.asStateFlow()

    fun update(change: (PlayerPrefs) -> PlayerPrefs) {
        val n = change(_value.value)
        prefs.edit().putBoolean("autoplay", n.autoplayNext).putBoolean("pip", n.pictureInPicture)
            .putFloat("speed", n.speed).putInt("seek", n.seekSeconds).putBoolean("swap_page_turn", n.swapPageTurn).apply()
        _value.value = n
    }
}

/** The video that should play after [current] in [queue], if any. */
fun nextInQueue(queue: List<String>, current: String): String? {
    val i = queue.indexOf(current)
    return if (i >= 0 && i + 1 < queue.size) queue[i + 1] else null
}
