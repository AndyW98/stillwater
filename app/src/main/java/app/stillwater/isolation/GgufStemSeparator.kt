package app.stillwater.isolation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Separates one instrument with the 53-stem GGUF model in [modelFile] (see [MvsepStems]) on the CPU.
 * The model works on 44.1 kHz stereo: each mono window is duplicated to both channels and the stem
 * averaged back to mono. Each 22 s window (20 s + 2 s overlap) is one model pass: the engine doesn't split it
 * again, and [PartIsolator]'s crossfade hides the seams. The model loads in [prepare], with only the chosen
 * instrument's mask estimator (the other 52 stay on disk); [close] frees it.
 *
 * The real engine ([StemEngine]) only runs on a device; tests pass a fake through [open].
 */
class GgufStemSeparator(
    private val modelFile: File,
    private val threads: Int = StemEngine.defaultThreads(),
    /** Opens [modelFile] with `threads`, loading only `stem`'s mask estimator. */
    private val open: (file: File, threads: Int, stem: Int) -> StemModel = { file, n, stem -> StemEngine.open(file.path, n, stem) },
) : PartSeparator {
    override val sampleRate = SAMPLE_RATE
    override val chunkSeconds = 20
    override val overlapSeconds = 2
    override val isPlaceholder = false
    override val modelKey: String get() = "${modelFile.length()}-${modelFile.lastModified()}"

    private var model: StemModel? = null
    private var stem: Int = -1

    override suspend fun prepare(query: PartQuery) {
        val name = when (query) {
            is PartQuery.Instrument -> query.name
        }
        val wanted = MvsepStems.stemFor(name) ?: throw IllegalArgumentException("The separation model has no part for \"$name\"")
        if (model != null && wanted != stem) close() // the loaded model only holds the previous instrument's weights
        stem = wanted
        if (model == null) {
            if (!modelFile.isFile) throw IOException("The separation model file is missing: ${modelFile.path}")
            val loaded = withContext(Dispatchers.IO) { open(modelFile, threads, wanted) }
            try {
                check(loaded.stemCount() == MvsepStems.names.size) {
                    "The separation model has ${loaded.stemCount()} parts; expected ${MvsepStems.names.size}"
                }
                check(loaded.sampleRate() == SAMPLE_RATE) {
                    "The separation model works at ${loaded.sampleRate()} Hz; expected $SAMPLE_RATE Hz"
                }
            } catch (e: Exception) {
                loaded.close()
                throw e
            }
            model = loaded
        }
    }

    override suspend fun separate(chunk: FloatArray): FloatArray {
        val m = checkNotNull(model) { "prepare() must run before separate()" }
        check(stem >= 0) { "no part selected" }
        val stereo = FloatArray(chunk.size * 2)
        for (i in chunk.indices) {
            stereo[2 * i] = chunk[i]
            stereo[2 * i + 1] = chunk[i]
        }
        val out = cancellable(m) { m.separate(stereo, stem) }
        check(out.size == stereo.size) { "the model returned ${out.size} samples for ${stereo.size}" }
        return FloatArray(chunk.size) { i -> (out[2 * i] + out[2 * i + 1]) * 0.5f }
    }

    override fun close() {
        model?.close()
        model = null
    }

    /** Runs the blocking [block] on the IO pool and cancels the native call if this coroutine is cancelled. */
    private suspend fun <T> cancellable(m: StemModel, block: () -> T): T = coroutineScope {
        val finished = CompletableDeferred<Unit>()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                finished.await()
            } finally {
                if (!finished.isCompleted) m.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) { block() }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // a cancelled run surfaces as cancellation, not a failure
            throw e
        } finally {
            finished.complete(Unit)
            watcher.cancel()
        }
    }

    companion object {
        const val SAMPLE_RATE = 44_100
    }
}
