package app.stillwater.ai.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** A set-up failure to show the owner as is (no retry). */
class ModelSetupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * An engine-specific preparation step (e.g. converting a checkpoint to GGUF): turns a model's [downloads] into
 * the installed file [out]. A port, so tests needn't load native code.
 */
fun interface ModelPreparer {
    fun prepare(downloads: List<File>, out: File, onProgress: (Float) -> Unit, isCancelled: () -> Boolean)
}

/**
 * Downloads a [ModelSpec]'s files into a set-up folder (resumable: each file grows in `<name>.part` and is
 * renamed when complete and verified), prepares the installed file and deletes the downloads.
 */
class ModelSetup(
    private val http: OkHttpClient,
    private val freeBytes: (File) -> Long = { it.usableSpace },
    /** The step for each [ModelPreparation] other than NONE (the app registers the isolation converter). */
    private val preparers: Map<ModelPreparation, ModelPreparer> = emptyMap(),
) {
    suspend fun run(spec: ModelSpec, setupDir: File, out: File, report: (ModelState) -> Unit) = withContext(Dispatchers.IO) {
        setupDir.mkdirs()
        out.parentFile?.mkdirs()
        val needed = requiredFreeBytes(spec, downloadedBytes(spec, setupDir))
        val free = freeBytes(setupDir)
        if (!hasRoom(free, needed)) {
            throw ModelSetupException(
                "Not enough space: setting up needs about ${formatModelSize(needed)} free, and ${formatModelSize(free)} is free",
            )
        }
        val total = spec.downloadBytes.coerceAtLeast(1L)
        var before = 0L
        for (d in spec.downloads) {
            val done = File(setupDir, d.fileName)
            if (!done.isFile) {
                val part = File(setupDir, d.fileName + ".part")
                val base = before
                download(d.url, part, d.sizeBytes) { bytes ->
                    report(ModelState.Downloading(((base + bytes).toFloat() / total).coerceIn(0f, 1f)))
                }
                if (d.sizeBytes != null && part.length() > d.sizeBytes) {
                    part.delete() // not the expected file: start it again
                    throw IOException("The download of ${d.fileName} is larger than expected")
                }
                if (d.sizeBytes != null && part.length() < d.sizeBytes) {
                    // Keep the bytes: the retry resumes from them with a Range request.
                    throw IOException("The download of ${d.fileName} stopped early")
                }
                if (d.sha256 != null) {
                    report(ModelState.Preparing(0f))
                    if (!sha256(part).equals(d.sha256, ignoreCase = true)) {
                        part.delete()
                        throw ModelSetupException("The downloaded model was damaged. Try again.")
                    }
                }
                if (!part.renameTo(done)) throw IOException("Can't save ${d.fileName}")
            }
            before += d.sizeBytes ?: done.length()
        }
        currentCoroutineContext().ensureActive()
        val files = spec.downloads.map { File(setupDir, it.fileName) }
        report(ModelState.Preparing(0f))
        when (spec.preparation) {
            ModelPreparation.NONE -> {
                out.delete()
                if (!files.single().renameTo(out)) throw IOException("Can't install the model file")
            }
            else -> {
                val preparer = preparers[spec.preparation]
                    ?: throw ModelSetupException("This app can't prepare that model (${spec.preparation})")
                val ctx = currentCoroutineContext()
                try {
                    preparer.prepare(files, out, { p -> report(ModelState.Preparing(p)) }) { !ctx.isActive }
                } catch (e: IOException) {
                    throw ModelSetupException("Couldn't prepare the model: ${e.message}", e)
                }
            }
        }
        setupDir.deleteRecursively()
    }

    /**
     * Downloads [url] into [part], resuming from its current length with a `Range` request. [onBytes] gets the
     * bytes in [part] so far.
     */
    suspend fun download(url: String, part: File, expectedSize: Long?, onBytes: (Long) -> Unit) {
        var offset = resumeOffset(if (part.isFile) part.length() else 0L, expectedSize)
        if (offset == 0L) part.delete()
        repeat(2) {
            val request = Request.Builder().url(url).apply { rangeHeader(offset)?.let { header("Range", it) } }.build()
            http.newCall(request).execute().use { response ->
                val action = resumeAction(response.code, offset, expectedSize, contentRangeStart(response.header("Content-Range")))
                when (action) {
                    ResumeAction.COMPLETE -> { onBytes(offset); return }
                    ResumeAction.RESTART_WITHOUT_RANGE -> { part.delete(); offset = 0L; return@use }
                    ResumeAction.FAIL -> throw IOException("Download failed (HTTP ${response.code})")
                    ResumeAction.APPEND, ResumeAction.RESTART -> {
                        val append = action == ResumeAction.APPEND
                        if (!append) offset = 0L
                        val body = response.body
                        FileOutputStream(part, append).use { sink ->
                            body.byteStream().use { source ->
                                val buf = ByteArray(1 shl 16)
                                var written = offset
                                var lastReport = -1L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = source.read(buf)
                                    if (n < 0) break
                                    sink.write(buf, 0, n)
                                    written += n
                                    if (written - lastReport >= REPORT_EVERY) {
                                        onBytes(written)
                                        lastReport = written
                                    }
                                }
                                onBytes(written)
                            }
                        }
                        return
                    }
                }
            }
        }
        throw IOException("Download failed: the server refused to resume")
    }

    enum class ResumeAction { APPEND, RESTART, COMPLETE, RESTART_WITHOUT_RANGE, FAIL }

    companion object {
        private const val REPORT_EVERY = 1L shl 20

        /** Spare room on top of what the files need. */
        const val FREE_SPACE_MARGIN = 50_000_000L

        /** Where to resume a `.part` of [partLength] bytes: 0 restarts (nothing yet, or longer than expected). */
        fun resumeOffset(partLength: Long, expectedSize: Long?): Long = when {
            partLength <= 0L -> 0L
            expectedSize != null && partLength > expectedSize -> 0L
            else -> partLength
        }

        fun rangeHeader(offset: Long): String? = if (offset > 0L) "bytes=$offset-" else null

        /** First byte of a `Content-Range: bytes 100-999/1000` header, or null. */
        fun contentRangeStart(header: String?): Long? =
            header?.trim()?.removePrefix("bytes")?.trim()?.substringBefore('-')?.toLongOrNull()

        /** What to do with the response to a request for [offset] onwards. */
        fun resumeAction(code: Int, offset: Long, expectedSize: Long?, rangeStart: Long?): ResumeAction = when {
            code == 206 && offset > 0L && rangeStart == offset -> ResumeAction.APPEND
            code == 206 && offset == 0L && (rangeStart == null || rangeStart == 0L) -> ResumeAction.RESTART
            code == 206 -> ResumeAction.RESTART_WITHOUT_RANGE
            code in 200..299 -> ResumeAction.RESTART
            code == 416 && expectedSize != null && offset == expectedSize -> ResumeAction.COMPLETE
            code == 416 -> ResumeAction.RESTART_WITHOUT_RANGE
            else -> ResumeAction.FAIL
        }

        /** Free bytes set-up needs: what's left to download plus the installed file (the downloads stay until it's written). */
        fun requiredFreeBytes(spec: ModelSpec, downloaded: Long): Long =
            (spec.downloadBytes - downloaded).coerceAtLeast(0L) +
                (if (spec.preparation == ModelPreparation.NONE) 0L else spec.installedBytes) + FREE_SPACE_MARGIN

        fun hasRoom(freeBytes: Long, neededBytes: Long): Boolean = freeBytes >= neededBytes

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Bytes of [spec]'s downloads already in [setupDir] (complete files and `.part`s). */
fun downloadedBytes(spec: ModelSpec, setupDir: File): Long = spec.downloads.sumOf { d ->
    val done = File(setupDir, d.fileName)
    val part = File(setupDir, d.fileName + ".part")
    when {
        done.isFile -> d.sizeBytes ?: done.length()
        part.isFile -> part.length()
        else -> 0L
    }
}
