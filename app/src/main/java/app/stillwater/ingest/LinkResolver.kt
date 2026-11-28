package app.stillwater.ingest

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Finds a downloadable media URL and a title in an HTML page, using only what the page
 * publishes openly: Open Graph / Twitter player meta tags and HTML5 <video>/<source> elements.
 *
 * Sites that hide media behind scripts/DRM (most large streaming platforms) expose none of
 * these, and ingestion fails with a clear message rather than guessing.
 */
object LinkResolver {
    data class PageInfo(val mediaUrls: List<String>, val title: String?)

    private val tagRegex = Regex("<(meta|video|source)\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val attrRegex = Regex("([a-zA-Z_:.-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
    private val titleRegex = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    private val metaVideoKeys = listOf(
        "og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream",
    )

    fun parse(baseUrl: String, html: String): PageInfo {
        val base = baseUrl.toHttpUrlOrNull()
        val meta = mutableMapOf<String, MutableList<String>>()
        val elementSources = mutableListOf<String>()

        for (m in tagRegex.findAll(html)) {
            val tag = m.groupValues[1].lowercase()
            val attrs = parseAttrs(m.groupValues[2])
            when (tag) {
                "meta" -> {
                    val key = (attrs["property"] ?: attrs["name"])?.lowercase() ?: continue
                    val content = attrs["content"] ?: continue
                    meta.getOrPut(key) { mutableListOf() }.add(content)
                }
                "video" -> attrs["src"]?.let(elementSources::add)
                "source" -> {
                    val type = attrs["type"]?.lowercase()
                    if (type == null || type.startsWith("video/")) attrs["src"]?.let(elementSources::add)
                }
            }
        }

        val candidates = metaVideoKeys.flatMap { meta[it].orEmpty() } + elementSources
        val resolved = candidates
            .map { unescape(it.trim()) }
            .filter { it.isNotBlank() && !it.startsWith("blob:") && !it.startsWith("data:") }
            .mapNotNull { raw -> base?.resolve(raw)?.toString() ?: raw.toHttpUrlOrNull()?.toString() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()

        val title = (meta["og:title"]?.firstOrNull() ?: meta["twitter:title"]?.firstOrNull()
            ?: titleRegex.find(html)?.groupValues?.get(1))
            ?.let { unescape(it).replace(Regex("\\s+"), " ").trim() }
            ?.takeIf { it.isNotBlank() }

        return PageInfo(resolved, title)
    }

    private fun parseAttrs(s: String): Map<String, String> =
        attrRegex.findAll(s).associate { m ->
            m.groupValues[1].lowercase() to (m.groups[3]?.value ?: m.groups[4]?.value ?: m.groups[5]?.value ?: "")
        }

    private fun unescape(s: String) = s
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
}
