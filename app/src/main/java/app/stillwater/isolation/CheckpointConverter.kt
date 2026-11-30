package app.stillwater.isolation

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * Turns a BS-RoFormer PyTorch checkpoint (`.ckpt`, as MVSep publishes it) and its YAML config into the
 * `q8_0` GGUF that [StemEngine] loads, on the phone, so no converted file has to be hosted anywhere.
 *
 * The native converter (`app/src/main/cpp/convert/`, in `libstillwater_stems.so`) reads the checkpoint's
 * zip index and pickle without PyTorch, streams one tensor at a time (the file is never loaded whole; on
 * the host the whole process peaked at about 92 MB for the 1.4 GB checkpoint) and writes what
 * BSRoformer.cpp's `convert_to_gguf.py --arch bs --dtype q8_0` writes: on the host the two outputs were
 * byte-identical for the 53-stem checkpoint (`scripts/ckpt-to-gguf/`), and so was this class's JNI path
 * run on a host JVM. The Android builds of the library, and the conversion's time and memory on a phone,
 * still need checking on a device.
 */
object CheckpointConverter {

    /** The model set-up step for [app.stillwater.ai.models.ModelPreparation.BS_ROFORMER_CHECKPOINT]: checkpoint, then config. */
    val preparer = app.stillwater.ai.models.ModelPreparer { downloads, out, onProgress, isCancelled ->
        convert(downloads[0], downloads[1], out, onProgress, isCancelled)
    }

    /**
     * Blocking. Writes `<out>.tmp` and renames it to [out] when complete; on failure or cancellation the
     * temporary file is deleted and [out] is untouched. [onProgress] gets 0..1 after each tensor (on the
     * calling thread). Cancels between tensors when [isCancelled] returns true or the thread is interrupted,
     * by throwing [CancellationException]. Other failures (unreadable or unsupported checkpoint, bad config,
     * disk full, library not loadable) are an [IOException] saying what went wrong.
     */
    @Throws(IOException::class)
    fun convert(
        ckpt: File,
        config: File,
        out: File,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) = convert(ckpt, config, out, onProgress, isCancelled, NativeCheckpointConverter)

    internal fun interface Engine {
        /** Writes [out]; [onTensor] (done, total) returning false cancels. Returns false when cancelled. */
        fun convert(ckpt: File, out: File, config: BsRoformerConfig, onTensor: (Int, Int) -> Boolean): Boolean
    }

    internal fun convert(
        ckpt: File,
        config: File,
        out: File,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
        engine: Engine,
    ) {
        val params = try {
            BsRoformerConfig.parse(config.readText())
        } catch (e: IllegalArgumentException) {
            throw IOException("Can't read the model config: ${e.message}", e)
        }
        if (!ckpt.isFile) throw IOException("Model checkpoint not found: ${ckpt.path}")
        val tmp = File(out.path + ".tmp")
        tmp.delete()
        fun cancelled() = isCancelled() || Thread.currentThread().isInterrupted
        try {
            if (cancelled()) throw CancellationException("Model conversion cancelled")
            val finished = engine.convert(ckpt, tmp, params) { done, total ->
                if (total > 0) onProgress(done.toFloat() / total)
                !cancelled()
            }
            if (!finished) throw CancellationException("Model conversion cancelled")
            if (!tmp.renameTo(out)) {
                out.delete()
                if (!tmp.renameTo(out)) throw IOException("Can't save the converted model as ${out.path}")
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }
}

/** The JNI half of [CheckpointConverter]; device-only. */
internal object NativeCheckpointConverter : CheckpointConverter.Engine {

    /** Called from native code by name (`onTensor(II)Z`). */
    private fun interface Listener {
        fun onTensor(done: Int, total: Int): Boolean
    }

    override fun convert(ckpt: File, out: File, config: BsRoformerConfig, onTensor: (Int, Int) -> Boolean): Boolean {
        StemsLibrary.requireLoaded()
        return nativeConvert(
            ckpt.path,
            out.path,
            config.nativeParams(),
            config.freqsPerBands.toIntArray(),
            Listener { done, total -> onTensor(done, total) },
        )
    }

    @JvmStatic private external fun nativeConvert(
        ckpt: String,
        out: String,
        params: IntArray,
        freqsPerBands: IntArray,
        listener: Listener,
    ): Boolean
}
