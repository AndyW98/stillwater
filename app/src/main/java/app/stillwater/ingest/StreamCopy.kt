package app.stillwater.ingest

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.FileKinds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream

internal object StreamCopy {
    /** Copies [input] into [dest], reporting fractional progress when [totalBytes] is known. */
    suspend fun copy(
        input: InputStream,
        dest: File,
        totalBytes: Long?,
        onProgress: suspend (Float?) -> Unit,
    ): Long {
        var written = 0L
        var lastReported = -1
        val buf = ByteArray(256 * 1024)
        dest.outputStream().use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                written += n
                if (totalBytes != null && totalBytes > 0) {
                    val pct = (written * 100 / totalBytes).toInt()
                    if (pct != lastReported) {
                        lastReported = pct
                        onProgress((written.toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                }
            }
        }
        return written
    }
}

internal object MediaTypes {
    private val extByMime = mapOf(
        "video/mp4" to "mp4", "video/webm" to "webm", "video/x-matroska" to "mkv",
        "video/quicktime" to "mov", "video/3gpp" to "3gp", "video/mp2t" to "ts",
        "video/x-msvideo" to "avi", "video/mpeg" to "mpg", "audio/mp4" to "m4a",
        "application/pdf" to "pdf",
    )

    /** Pages, not files: a link answering with these is scanned for a video instead. */
    private val pageMimes = setOf("text/html", "application/xhtml+xml")

    /** A plausible file extension (keeps odd URL tails like `.php/123` or `.com` out). */
    private val sane = Regex("[a-z0-9]{1,8}")

    private fun extensionOf(nameOrUrl: String?): String? =
        nameOrUrl?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('/')
            ?.substringAfterLast('.', "")?.lowercase()?.takeIf { sane.matches(it) }

    /**
     * The extension to store a file under: a known one from the name, else the MIME type's,
     * else whatever the name has, else `mp4` for unknown video/audio types and `bin` for the rest.
     */
    fun extensionFor(mime: String?, nameOrUrl: String?): String {
        val fromName = extensionOf(nameOrUrl)
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        return when {
            fromName != null && FileKinds.detect(null, "x.$fromName") != FileKind.OTHER -> fromName
            m != null && extByMime.containsKey(m) -> extByMime.getValue(m)
            fromName != null -> fromName
            m != null && (m.startsWith("video/") || m.startsWith("audio/")) -> "mp4"
            else -> "bin"
        }
    }

    fun mimeForExtension(ext: String): String? =
        extByMime.entries.firstOrNull { it.value == ext.lowercase() }?.key ?: when (ext.lowercase()) {
            "m4v" -> "video/mp4"
            else -> null
        }

    /**
     * A single downloadable file: any response that isn't a web page. HLS/DASH manifests
     * (`.m3u8`, `.mpd`, `audio/mpegurl`…) are not: they list segments, so they go to the
     * extractor, which merges them. Without a type, a video or PDF extension decides.
     */
    fun looksLikeFile(mime: String?, url: String): Boolean {
        if (LinkResolver.isManifestType(mime) || LinkResolver.isManifest(url)) return false
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        if (!m.isNullOrEmpty()) return m !in pageMimes
        val ext = extensionOf(url) ?: return false
        return FileKinds.detect(null, "x.$ext") != FileKind.OTHER
    }

    /** A [looksLikeFile] response that is a video (or audio): what a page's video link must return. */
    fun looksLikeVideo(mime: String?, url: String): Boolean =
        looksLikeFile(mime, url) && FileKinds.detect(mime, "x." + (extensionOf(url) ?: "")) == FileKind.VIDEO
}
