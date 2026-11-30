package app.stillwater.isolation

import java.io.IOException

/** A loaded multi-stem separation model (port, so [GgufStemSeparator] can be tested without native code). */
interface StemModel : AutoCloseable {
    fun stemCount(): Int
    fun sampleRate(): Int

    /** Blocking: returns [stem] of [stereoInterleaved] (L, R, L, R, …), the same length as the input. */
    fun separate(stereoInterleaved: FloatArray, stem: Int): FloatArray

    /**
     * Stops a running [separate] early (it then throws an [java.io.IOException]); safe from any thread.
     * Sticky: later [separate] calls fail too, so a cancel that lands just before a call isn't lost.
     */
    fun cancel()
}

/**
 * BSRoformer.cpp + ggml (CPU backend) through JNI (`libstillwater_stems.so`, built from `app/src/main/cpp`,
 * patched as `bsroformer/PATCHES.md` describes). [separate] hands the whole buffer to the engine's `Process`,
 * which chunks it itself with the model's default chunk size and overlap and runs only the selected stem's
 * mask estimator.
 *
 * Never run in the build container (no device there): library loading, model loading, separation output,
 * speed, memory use, cancellation and the CPU feature check all still need checking on a real device. On a
 * device whose CPU lacks the instructions the engine is built for (arm64 needs the dot-product extension,
 * armeabi-v7a needs NEON), or where the library can't load, [open] fails with an [IOException] saying part
 * isolation isn't supported on this device. On armeabi-v7a a 32-bit process may not fit the model in memory;
 * loading then fails with an [IOException] too.
 */
class StemEngine private constructor(@Volatile private var handle: Long) : StemModel {

    /** Held for every native call but [cancel]. */
    private val lock = Any()

    /** Guards [handle] against being freed while [cancel] uses it. */
    private val cancelLock = Any()

    override fun stemCount(): Int = synchronized(lock) { nativeStemCount(live()) }

    override fun sampleRate(): Int = synchronized(lock) { nativeSampleRate(live()) }

    override fun separate(stereoInterleaved: FloatArray, stem: Int): FloatArray {
        require(stereoInterleaved.size % 2 == 0) { "stereo input needs an even number of samples" }
        return synchronized(lock) {
            val h = live()
            require(stem in 0 until nativeStemCount(h)) { "stem $stem is out of range" }
            nativeSeparate(h, stereoInterleaved, stem)
        }
    }

    override fun cancel() {
        // Not under [lock]: it must reach a separate() that holds it.
        synchronized(cancelLock) {
            val h = handle
            if (h != 0L) nativeCancel(h)
        }
    }

    /** Stops a running [separate], waits for it, and frees the model. */
    override fun close() {
        cancel()
        synchronized(lock) {
            val h = synchronized(cancelLock) { handle.also { handle = 0L } }
            if (h != 0L) nativeClose(h)
        }
    }

    private fun live(): Long = handle.also { check(it != 0L) { "stem engine is closed" } }

    companion object {
        private const val LIBRARY = "stillwater_stems"
        private const val UNSUPPORTED = "Part isolation isn't supported on this device"

        private val loadError: Throwable? by lazy {
            try {
                System.loadLibrary(LIBRARY)
                null
            } catch (e: UnsatisfiedLinkError) {
                e
            } catch (e: SecurityException) {
                e
            }
        }

        /** Default compute threads: at most 4, so the phone stays responsive. */
        fun defaultThreads(): Int = minOf(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1)

        /** Loads the native library (once) and the model at [modelPath]; blocking. */
        @Throws(IOException::class)
        fun open(modelPath: String, threads: Int = defaultThreads()): StemEngine {
            loadError?.let { throw IOException(UNSUPPORTED, it) }
            if (!nativeCpuSupported()) {
                throw IOException("$UNSUPPORTED: its processor lacks the instructions the engine needs")
            }
            val h = nativeOpen(modelPath, threads.coerceAtLeast(1))
            if (h == 0L) throw IOException("Could not load the separation model from $modelPath")
            return StemEngine(h)
        }

        @JvmStatic private external fun nativeCpuSupported(): Boolean
        @JvmStatic private external fun nativeOpen(modelPath: String, threads: Int): Long
        @JvmStatic private external fun nativeStemCount(handle: Long): Int
        @JvmStatic private external fun nativeSampleRate(handle: Long): Int
        @JvmStatic private external fun nativeSeparate(handle: Long, stereoInterleaved: FloatArray, stem: Int): FloatArray
        @JvmStatic private external fun nativeCancel(handle: Long)
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
