package app.stillwater.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Collections

/**
 * Temporary copies of peers' PDFs, so the reader can view one: `PdfRenderer` needs a seekable
 * local file, and a peer only streams. Copies live in the app's cache ([dir], `cacheDir/peer-view`),
 * never in the library: the reader releases its copy when it closes and [sweep] clears leftovers
 * at start-up. Keeping a peer's file is still only ever an explicit download.
 */
class PeerViewCache(private val dir: File, private val http: OkHttpClient) {
    /** Ids being fetched or held right now; [sweep] leaves them alone. */
    private val active: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /**
     * Downloads [url] to `<id>.part`, then renames it to `<id>.pdf` and returns that. Any failure
     * or cancellation deletes the partial copy. [onProgress] gets 0..1, or null for an unknown length.
     */
    suspend fun fetch(url: String, id: String, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        val name = safe(id)
        val part = File(dir, "$name.part")
        val done = File(dir, "$name.pdf")
        active += name
        try {
            dir.mkdirs()
            val call = http.newCall(Request.Builder().url(url).get().build())
            coroutineScope {
                // A blocking read doesn't notice cancellation: cancelling the call unblocks it.
                val canceller = launch { try { awaitCancellation() } finally { call.cancel() } }
                try {
                    call.execute().use { r ->
                        if (!r.isSuccessful) throw IOException("The other device responded ${r.code}")
                        val total = r.body.contentLength().takeIf { it > 0 }
                        var written = 0L
                        r.body.byteStream().use { input ->
                            part.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    written += n
                                    onProgress(total?.let { (written.toFloat() / it).coerceIn(0f, 1f) })
                                }
                            }
                        }
                        if (total != null && written != total) throw IOException("Download incomplete ($written of $total bytes).")
                    }
                } finally {
                    canceller.cancel()
                }
            }
            ensureActive()
            done.delete()
            if (!part.renameTo(done)) throw IOException("Couldn't keep the downloaded copy")
            onProgress(1f)
            done
        } catch (e: Throwable) {
            part.delete()
            done.delete()
            active -= name
            ensureActive() // cancelled: the cut connection is the cancellation, not a failure
            throw e
        }
    }

    /** Deletes the copy fetched as [id] (a no-op when there is none). */
    fun release(id: String) {
        val name = safe(id)
        File(dir, "$name.part").delete()
        File(dir, "$name.pdf").delete()
        active -= name
    }

    /** Deletes every copy not in use. Blocking: call it off the main thread (done at app start). */
    fun sweep() {
        dir.listFiles()?.forEach { f ->
            if (f.name.substringBeforeLast('.') !in active) f.deleteRecursively()
        }
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
}
