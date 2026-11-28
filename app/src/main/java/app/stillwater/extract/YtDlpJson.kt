package app.stillwater.extract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Parses `yt-dlp --dump-single-json --flat-playlist` output into [LinkInfo]. */
object YtDlpJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String, requestedUrl: String): LinkInfo {
        // yt-dlp may print warnings before the JSON; take the last line that is a JSON object.
        val line = text.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{") }
            ?: throw IllegalArgumentException("Extractor returned no metadata")
        val o = json.parseToJsonElement(line) as JsonObject
        val page = o.str("webpage_url") ?: o.str("original_url") ?: requestedUrl

        return if (o.str("_type") == "playlist" || o["entries"] is JsonArray) {
            val entries = (o["entries"] as? JsonArray).orEmpty().mapNotNull { e ->
                val eo = e as? JsonObject ?: return@mapNotNull null
                // Accept absolute URLs and root-relative paths; a bare id (older yt-dlp flat
                // output) isn't a fetchable URL on its own.
                val raw = eo.str("url")?.takeIf { "://" in it || it.startsWith("/") } ?: eo.str("webpage_url")
                val url = raw?.let { resolve(page, it) }
                    ?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return@mapNotNull null
                LinkInfo.Entry(url, eo.str("title"), eo.num("duration"))
            }
            LinkInfo.Playlist(o.str("title"), page, o.str("uploader") ?: o.str("channel"), entries)
        } else {
            val heights = (o["formats"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.let { f -> (f["height"] as? JsonPrimitive)?.intOrNull } }
                .plus(listOfNotNull((o["height"] as? JsonPrimitive)?.intOrNull))
                .filter { it > 0 }.distinct().sortedDescending()
            LinkInfo.Single(
                title = o.str("title")?.takeIf { it.isNotBlank() },
                webpageUrl = page,
                uploader = o.str("uploader") ?: o.str("channel"),
                durationSec = o.num("duration"),
                thumbnailUrl = (o.str("thumbnail") ?: bestThumbnail(o))?.let { resolve(page, it) },
                site = o.str("extractor_key") ?: o.str("extractor"),
                heights = heights,
            )
        }
    }

    private fun bestThumbnail(o: JsonObject): String? =
        (o["thumbnails"] as? JsonArray)?.lastOrNull()?.let { (it as? JsonObject)?.str("url") }

    /** Thumbnails/entries may be relative to the page (seen with the generic extractor). */
    private fun resolve(page: String, ref: String): String =
        page.toHttpUrlOrNull()?.resolve(ref)?.toString() ?: ref

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.num(key: String): Double? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
