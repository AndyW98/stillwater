package app.stillwater.isolation

import java.io.IOException

/** Loads `libstillwater_stems.so` (the stem engine and the checkpoint converter) once. */
internal object StemsLibrary {
    private const val LIBRARY = "stillwater_stems"
    const val UNSUPPORTED = "Part isolation isn't supported on this device"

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

    @Throws(IOException::class)
    fun requireLoaded() {
        loadError?.let { throw IOException(UNSUPPORTED, it) }
    }
}
