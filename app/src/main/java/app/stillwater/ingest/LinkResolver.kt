package app.stillwater.ingest

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Finds videos in an HTML page using only what the page publishes openly:
 *  - Open Graph / Twitter player meta tags and HTML5 `<video>`/`<source>` elements;
 *  - media URLs written into the page source (player configs, often JSON-escaped);
 *  - `<iframe>` embeds from video hosts, for the site-aware extractor to read.
 *
 * Pages that build their player only in JavaScript, or use DRM, expose none of these, and
 * ingestion fails with a clear message rather than guessing.
 */
object LinkResolver {
    data class PageInfo(
        /** Direct media files, best first: downloadable with a plain HTTP GET. */
        val mediaUrls: List<String>,
        val title: String?,
        /** HLS/DASH manifests: need the extractor (segments are merged with ffmpeg). */
        val streamUrls: List<String> = emptyList(),
        /** Embedded players (`<iframe>`) the extractor may recognise. */
        val embedUrls: List<String> = emptyList(),
        /** The page's preview image (`og:image`), if any. */
        val imageUrl: String? = null,
    ) {
        /** Everything worth offering, files first. */
        val all: List<String> get() = (mediaUrls + streamUrls + embedUrls).distinct()
    }

    private val tagRegex = Regex("<(meta|video|source|iframe)\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val attrRegex = Regex("([a-zA-Z_:.-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
    private val titleRegex = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Absolute media URLs anywhere in the source, e.g. `file: "https://cdn/x.mp4"` in a player config. */
    private val sourceUrlRegex = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:mp4|m4v|webm|mov|mkv|m3u8|mpd)(?:\\?[^\\s\"'<>\\\\]*)?(?=[\\s\"'<>\\\\,;)]|$)",
        RegexOption.IGNORE_CASE,
    )

    private val metaVideoKeys = listOf(
        "og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream",
    )
    private val streamTypes = setOf(
        "application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/mpegurl", "audio/x-mpegurl",
        "application/dash+xml",
    )

    /** Iframes that are never videos: ads, analytics, comments, social widgets, captchas, maps. */
    private val nonVideoEmbedHosts = listOf(
        "doubleclick.", "googlesyndication.", "googletagmanager.", "google-analytics.", "googleads.",
        "facebook.com/plugins", "platform.twitter.", "disqus.", "recaptcha", "hcaptcha.", "challenges.cloudflare.",
        "google.com/maps", "maps.google.", "instagram.com/embed", "about:blank",
    )

    fun parse(baseUrl: String, html: String): PageInfo {
        val base = baseUrl.toHttpUrlOrNull()
        val meta = mutableMapOf<String, MutableList<String>>()
        val elementSources = mutableListOf<String>()
        val elementStreams = mutableListOf<String>()
        val iframes = mutableListOf<String>()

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
                    val type = attrs["type"]?.lowercase()?.substringBefore(';')?.trim()
                    val src = attrs["src"] ?: continue
                    when {
                        type != null && type in streamTypes -> elementStreams.add(src)
                        type == null || type.startsWith("video/") -> elementSources.add(src)
                    }
                }
                "iframe" -> (attrs["src"] ?: attrs["data-src"])?.let(iframes::add)
            }
        }

        // Player configs often JSON-escape slashes (https:\\/\\/cdn\\/x.mp4).
        val unescapedSource = html.replace("\\/", "/").replace("\\u002F", "/", ignoreCase = true)
        val fromSource = sourceUrlRegex.findAll(unescapedSource).map { it.value }.toList()
        val candidates = (metaVideoKeys.flatMap { meta[it].orEmpty() } + elementSources + fromSource)
            .let { clean(base, it) }
        val files = candidates.filterNot(::isManifest)
        val streams = (clean(base, elementStreams) + candidates.filter(::isManifest)).distinct()
        val embeds = clean(base, iframes)
            .filter { url -> nonVideoEmbedHosts.none { it in url.lowercase() } }
            .filterNot { it in files || it in streams }

        val title = (meta["og:title"]?.firstOrNull() ?: meta["twitter:title"]?.firstOrNull()
            ?: titleRegex.find(html)?.groupValues?.get(1))
            ?.let { unescape(it).replace(Regex("\\s+"), " ").trim() }
            ?.takeIf { it.isNotBlank() }

        val image = (meta["og:image:secure_url"] ?: meta["og:image"] ?: meta["twitter:image"])
            ?.let { clean(base, it) }?.firstOrNull()

        return PageInfo(files, title, streams, embeds, image)
    }

    /** HLS/DASH manifest by URL (path extension). */
    fun isManifest(url: String): Boolean {
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return ext == "m3u8" || ext == "mpd"
    }

    /** HLS/DASH manifest by Content-Type. */
    fun isManifestType(mime: String?): Boolean =
        mime?.lowercase()?.substringBefore(';')?.trim() in streamTypes

    private fun clean(base: okhttp3.HttpUrl?, raw: List<String>): List<String> = raw
        .map { unescape(it.trim()) }
        .filter { it.isNotBlank() && !it.startsWith("blob:") && !it.startsWith("data:") && !it.startsWith("javascript:") }
        .mapNotNull { r -> base?.resolve(r)?.toString() ?: r.toHttpUrlOrNull()?.toString() }
        .filter { it.startsWith("http://") || it.startsWith("https://") }
        .distinct()

    private fun parseAttrs(s: String): Map<String, String> =
        attrRegex.findAll(s).associate { m ->
            m.groupValues[1].lowercase() to (m.groups[3]?.value ?: m.groups[4]?.value ?: m.groups[5]?.value ?: "")
        }

    private fun unescape(s: String) = s
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
}
