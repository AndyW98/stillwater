package app.stillwater.ingest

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
    )
    private val videoExts = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp", "ts", "avi", "mpg", "mpeg")

    fun extensionFor(mime: String?, nameOrUrl: String?): String {
        val fromName = nameOrUrl?.substringBefore('?')?.substringAfterLast('/')
            ?.substringAfterLast('.', "")?.lowercase()
        return when {
            !fromName.isNullOrBlank() && fromName in videoExts -> fromName
            mime != null && extByMime.containsKey(mime.lowercase()) -> extByMime.getValue(mime.lowercase())
            else -> "mp4"
        }
    }

    fun mimeForExtension(ext: String): String? =
        extByMime.entries.firstOrNull { it.value == ext.lowercase() }?.key ?: when (ext.lowercase()) {
            "m4v" -> "video/mp4"
            else -> null
        }

    /**
     * A single downloadable media file. HLS/DASH manifests (`.m3u8`, `.mpd`, `audio/mpegurl`…)
     * are not: they list segments, so they go to the extractor, which merges them.
     */
    fun looksLikeMedia(mime: String?, url: String): Boolean {
        if (LinkResolver.isManifestType(mime) || LinkResolver.isManifest(url)) return false
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        if (m != null && (m.startsWith("video/") || m.startsWith("audio/"))) return true
        val ext = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return (m == null || m == "application/octet-stream" || m == "binary/octet-stream") && ext in videoExts
    }
}
