package app.stillwater.ingest

import app.stillwater.extract.Downloaded
import app.stillwater.extract.LinkExtractor
import app.stillwater.extract.LinkInfo
import app.stillwater.extract.Quality
import app.stillwater.extract.UnsupportedLinkByExtractorException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * The site-aware extractor (yt-dlp) first; when it finds nothing on a page, the page is scanned
 * with [LinkResolver] (MeTube-style "find the videos on this page"):
 *  - [inspect]: one video found → a single video; several → a pick list, like a playlist, whose
 *    entries are the files, streams and embeds found (each added through the normal pipeline);
 *  - [download] of a page the extractor rejects → its first stream or embed, through the extractor.
 *    Pages with only direct files are left to the plain HTTP path ([SmartLinkAcquirer]).
 */
class PageScanningExtractor(
    private val inner: LinkExtractor,
    private val client: OkHttpClient,
    private val maxHtmlBytes: Long = 2L * 1024 * 1024,
) : LinkExtractor {

    override suspend fun inspect(url: String): LinkInfo {
        val info = try {
            inner.inspect(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fromPage(url) ?: throw e
        }
        // The generic extractor can return an empty "playlist" for a page it half-understood.
        if (info is LinkInfo.Playlist && info.entries.isEmpty()) return fromPage(url) ?: info
        return info
    }

    override suspend fun download(
        url: String,
        quality: Quality,
        outDir: File,
        baseName: String,
        subtitleLangs: List<String>,
        onProgress: suspend (Float?) -> Unit,
    ): Downloaded = try {
        inner.download(url, quality, outDir, baseName, subtitleLangs, onProgress)
    } catch (e: UnsupportedLinkByExtractorException) {
        val page = scan(url) ?: throw e
        val target = (page.streamUrls + page.embedUrls).firstOrNull() ?: throw e
        inner.download(target, quality, outDir, baseName, subtitleLangs, onProgress)
    }

    override suspend fun version(): String? = inner.version()

    override suspend fun update(): Boolean = inner.update()

    /** What the page itself offers, or null if it offers nothing (or can't be read). */
    private suspend fun fromPage(url: String): LinkInfo? {
        val page = scan(url) ?: return null
        val found = page.all
        if (found.isEmpty()) return null
        if (found.size == 1) {
            val only = found.single()
            if (only !in page.mediaUrls) {
                // A stream or embed: the extractor can usually tell us more about it directly.
                when (val info = runCatching { inner.inspect(only) }.getOrNull()) {
                    is LinkInfo.Single -> return info.copy(
                        title = info.title ?: page.title,
                        thumbnailUrl = info.thumbnailUrl ?: page.imageUrl,
                    )
                    is LinkInfo.Playlist -> if (info.entries.isNotEmpty()) return info
                    null -> Unit
                }
            }
            return LinkInfo.Single(
                title = page.title ?: TitleHeuristics.fromUrl(only),
                webpageUrl = url,
                uploader = null,
                durationSec = null,
                thumbnailUrl = page.imageUrl,
                site = SITE,
                heights = emptyList(),
            )
        }
        return LinkInfo.Playlist(
            title = page.title,
            webpageUrl = url,
            uploader = null,
            entries = found.mapIndexed { i, u -> LinkInfo.Entry(u, entryTitle(page.title, u, i), null) },
            foundOnPage = true,
        )
    }

    private suspend fun scan(url: String): LinkResolver.PageInfo? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val ct = r.header("Content-Type")?.lowercase().orEmpty()
                if (!ct.contains("html")) return@use null
                LinkResolver.parse(r.request.url.toString(), r.peekBody(maxHtmlBytes).string())
            }
        }.getOrNull()
    }

    private fun entryTitle(pageTitle: String?, url: String, index: Int): String =
        if (pageTitle != null) "$pageTitle (${index + 1})" else TitleHeuristics.fromUrl(url)

    companion object {
        /** [LinkInfo.Single.site] for videos found by scanning the page. */
        const val SITE = "Page"
    }
}
