package app.stillwater.ui.note

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings → Notes. Web pictures stay off by default: opening a note shouldn't contact outside servers. */
class NoteSettings(context: Context) {
    private val prefs = context.getSharedPreferences("notes", Context.MODE_PRIVATE)
    private val _webPictures = MutableStateFlow(prefs.getBoolean(KEY, false))
    val webPictures: StateFlow<Boolean> = _webPictures.asStateFlow()

    fun setWebPictures(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
        _webPictures.value = on
    }

    private companion object { const val KEY = "web_pictures" }
}

/** Hosts of the http(s) pictures a note shows (`![alt](https://…)` or `<img src="https://…">`), in order, once each. */
internal fun webPictureHosts(markdown: String): List<String> =
    PICTURE.findAll(markdown).mapNotNull { m ->
        val url = m.groupValues[1].ifEmpty { m.groupValues[2] }
        url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').lowercase().ifEmpty { null }
    }.distinct().toList()

private val PICTURE = Regex("""!\[[^\]]*]\(\s*<?(https?://[^\s)>]+)|<img\b[^>]*\bsrc\s*=\s*["'](https?://[^"']+)""", RegexOption.IGNORE_CASE)
