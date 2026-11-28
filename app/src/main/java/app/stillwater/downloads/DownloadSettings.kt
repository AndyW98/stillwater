package app.stillwater.downloads

import android.content.Context
import app.stillwater.extract.Quality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DownloadPrefs(
    /** How many items may download/copy at the same time. */
    val maxConcurrent: Int = 2,
    /** Only download links on unmetered (Wi-Fi/Ethernet) networks. */
    val wifiOnly: Boolean = false,
    /** Pre-selected quality in the add sheet. */
    val defaultQuality: Quality = Quality.BEST,
    /** Save subtitles alongside videos downloaded from sites. */
    val subtitles: Boolean = false,
) {
    companion object { val CONCURRENCY_RANGE = 1..4 }
}

/** Download preferences, persisted per device. */
class DownloadSettings(context: Context) {
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val _value = MutableStateFlow(read())
    val value: StateFlow<DownloadPrefs> = _value.asStateFlow()

    private fun read() = DownloadPrefs(
        maxConcurrent = prefs.getInt("max", 2).coerceIn(DownloadPrefs.CONCURRENCY_RANGE),
        wifiOnly = prefs.getBoolean("wifi_only", false),
        defaultQuality = Quality.fromId(prefs.getString("quality", null)),
        subtitles = prefs.getBoolean("subtitles", false),
    )

    fun update(change: (DownloadPrefs) -> DownloadPrefs) {
        val next = change(_value.value).let { it.copy(maxConcurrent = it.maxConcurrent.coerceIn(DownloadPrefs.CONCURRENCY_RANGE)) }
        prefs.edit()
            .putInt("max", next.maxConcurrent)
            .putBoolean("wifi_only", next.wifiOnly)
            .putString("quality", next.defaultQuality.name)
            .putBoolean("subtitles", next.subtitles)
            .apply()
        _value.value = next
    }
}
