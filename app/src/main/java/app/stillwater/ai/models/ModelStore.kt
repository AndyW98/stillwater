package app.stillwater.ai.models

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Where a use case's model stands. */
sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val progress: Float) : ModelState
    data class Preparing(val progress: Float) : ModelState
    data class Ready(val file: File, val isCustom: Boolean) : ModelState
    data class Failed(val message: String) : ModelState
}

/** Runs [ModelSetup] in the background (WorkManager in the app, a fake in tests). */
interface ModelSetupJobs {
    /** Queues the setup of [useCase]; [replace] restarts a queued one (e.g. with new network rules). */
    fun enqueue(useCase: UseCase, wifiOnly: Boolean, replace: Boolean = false)
    fun cancel(useCase: UseCase)
}

/** Thrown when a use case's engine is asked for before its model is ready (the message says what to set up). */
class ModelNotReadyException(message: String) : IOException(message)

/** "Set up Speak to the assistant in Settings → AI first": what to do when [useCase] has no model. */
fun setUpFirstMessage(useCase: UseCase) = "Set up ${useCase.title} in Settings → AI first"

/**
 * On-device AI model files, one per [UseCase], in [root] (`filesDir/models/`: app-private, never in the
 * library, in peer catalogs or in backups). The default model is downloaded and prepared by [ModelSetupWorker];
 * use cases with the same default model share its installed file. A ready-made model file from this device (in
 * the use case's [ModelFormat]) can stand in for it ([useCustom]).
 */
class ModelStore(
    val root: File,
    private val prefs: SharedPreferences,
    private val jobs: ModelSetupJobs,
    private val chatDefault: ModelSpec = ModelRegistry.chatModel,
    private val openUri: (String) -> InputStream?,
) {
    private val states = UseCase.entries.associateWith { MutableStateFlow(initialState(it)) }
    private val selections = UseCase.entries.associateWith { MutableStateFlow(prefs.getBoolean(selectedKey(it), false)) }

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(WIFI_ONLY, true))
    /** Downloads wait for an unmetered network (on by default). */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    init {
        // A set-up still marked pending (e.g. the app was updated or its jobs cleared) is queued again; KEEP leaves a live one alone.
        UseCase.entries.filter { pending(it) }.forEach { jobs.enqueue(it, wifiOnly.value) }
    }

    fun state(useCase: UseCase): StateFlow<ModelState> = states.getValue(useCase).asStateFlow()

    /** Whether the owner ticked [useCase] in Settings → AI. */
    fun selected(useCase: UseCase): StateFlow<Boolean> = selections.getValue(useCase).asStateFlow()

    fun setSelected(useCase: UseCase, on: Boolean) {
        prefs.edit().putBoolean(selectedKey(useCase), on).apply()
        selections.getValue(useCase).value = on
    }

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(WIFI_ONLY, on).apply()
        _wifiOnly.value = on
        UseCase.entries.filter { pending(it) }.forEach { jobs.enqueue(it, on, replace = true) }
    }

    fun defaultSpec(useCase: UseCase): ModelSpec =
        if (useCase == UseCase.CHAT_ON_DEVICE) chatDefault else ModelRegistry.defaultFor(useCase)

    fun defaultFile(useCase: UseCase) = File(root, defaultSpec(useCase).installedFileName)
    fun customFile(useCase: UseCase) = File(root, "custom-${useCase.id}.${defaultSpec(useCase).format.extension}")

    /** Downloads in progress, kept between attempts so a download resumes (per use case, so cancelling one leaves others). */
    fun setupDir(useCase: UseCase) = File(root, ".setup-${useCase.id}")

    /** Ticks [useCase] and starts downloading its default model (no-op when a model is ready or set-up is queued). */
    fun setUp(useCase: UseCase) {
        setSelected(useCase, true)
        val state = states.getValue(useCase)
        if (state.value is ModelState.Ready || pending(useCase)) return
        prefs.edit().putBoolean(pendingKey(useCase), true).apply()
        state.value = ModelState.Downloading(downloadedFraction(useCase))
        jobs.enqueue(useCase, wifiOnly.value)
    }

    /** Stops a queued or running set-up and deletes its partial downloads. */
    fun cancelSetup(useCase: UseCase) {
        jobs.cancel(useCase)
        prefs.edit().putBoolean(pendingKey(useCase), false).apply()
        setupDir(useCase).deleteRecursively()
        states.getValue(useCase).value = resolve(useCase)
    }

    /** AI was turned off: no set-up keeps running. Installed models stay. */
    fun cancelAllSetups() = UseCase.entries.filter { pending(it) }.forEach(::cancelSetup)

    /**
     * Copies the picked file at [uri] in as [useCase]'s model. Returns an error message, or null when done.
     * Only a file in the use case's [ModelFormat] is accepted; it isn't otherwise checked (a wrong model fails
     * when it's used).
     */
    suspend fun useCustom(useCase: UseCase, uri: String): String? = withContext(Dispatchers.IO) {
        root.mkdirs()
        val target = customFile(useCase)
        val tmp = File(root, target.name + ".tmp")
        try {
            val input = openUri(uri) ?: return@withContext "Can't open that file"
            input.use { stream ->
                val format = defaultSpec(useCase).format
                val head = ByteArray(GGUF_MAGIC.size)
                val n = stream.readNBytesCompat(head)
                if (!matches(format, head.copyOf(n))) return@withContext "That isn't a ${format.label} model file"
                tmp.outputStream().use { out ->
                    out.write(head, 0, n)
                    stream.copyTo(out, 1 shl 16)
                }
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("Can't save the model file")
            }
            prefs.edit().putBoolean(customKey(useCase), true).apply()
            setSelected(useCase, true)
            states.getValue(useCase).value = resolve(useCase)
            null
        } catch (e: IOException) {
            "Couldn't copy the model: ${e.message ?: "unknown error"}"
        } finally {
            tmp.delete()
        }
    }

    /** Drops the custom file; the default model is used again if it's on the phone. */
    fun backToDefault(useCase: UseCase) {
        prefs.edit().putBoolean(customKey(useCase), false).apply()
        customFile(useCase).delete()
        states.getValue(useCase).value = if (pending(useCase)) ModelState.Downloading(downloadedFraction(useCase)) else resolve(useCase)
    }

    /** Deletes every file of [useCase]'s model (and stops its set-up). */
    fun delete(useCase: UseCase) {
        cancelSetup(useCase)
        prefs.edit().putBoolean(customKey(useCase), false).apply()
        customFile(useCase).delete()
        defaultFile(useCase).delete()
        states.getValue(useCase).value = ModelState.Missing
        refreshSharing(useCase)
    }

    /** "Delete all AI data": stops every set-up and deletes every model file and choice made here. */
    fun deleteAll() {
        UseCase.entries.forEach(jobs::cancel)
        prefs.edit().clear().apply()
        root.deleteRecursively()
        _wifiOnly.value = true
        UseCase.entries.forEach {
            selections.getValue(it).value = false
            states.getValue(it).value = ModelState.Missing
        }
    }

    /** The ready model file of [useCase], or null. */
    fun readyFile(useCase: UseCase): File? = (states.getValue(useCase).value as? ModelState.Ready)?.file

    // Called by the set-up worker.

    internal fun report(useCase: UseCase, state: ModelState) {
        if (pending(useCase)) states.getValue(useCase).value = state
    }

    internal fun finishSetup(useCase: UseCase) {
        prefs.edit().putBoolean(pendingKey(useCase), false).apply()
        states.getValue(useCase).value = resolve(useCase)
        refreshSharing(useCase)
    }

    /** Other use cases with the same default model see its file arrive or go. */
    private fun refreshSharing(useCase: UseCase) {
        val file = defaultSpec(useCase).installedFileName
        UseCase.entries.filter { it != useCase && defaultSpec(it).installedFileName == file && !pending(it) }
            .forEach { states.getValue(it).value = resolve(it) }
    }

    internal fun failSetup(useCase: UseCase, message: String) {
        prefs.edit().putBoolean(pendingKey(useCase), false).apply()
        states.getValue(useCase).value = ModelState.Failed(message)
    }

    internal fun pending(useCase: UseCase) = prefs.getBoolean(pendingKey(useCase), false)

    private fun initialState(useCase: UseCase): ModelState {
        val ready = resolve(useCase)
        return if (ready is ModelState.Missing && pending(useCase)) ModelState.Downloading(downloadedFraction(useCase)) else ready
    }

    private fun resolve(useCase: UseCase): ModelState {
        val custom = customFile(useCase)
        if (prefs.getBoolean(customKey(useCase), false) && custom.isFile) return ModelState.Ready(custom, isCustom = true)
        val default = defaultFile(useCase)
        return if (default.isFile) ModelState.Ready(default, isCustom = false) else ModelState.Missing
    }

    private fun downloadedFraction(useCase: UseCase): Float {
        val spec = defaultSpec(useCase)
        val total = spec.downloadBytes
        if (total <= 0) return 0f
        return (downloadedBytes(spec, setupDir(useCase)).toFloat() / total).coerceIn(0f, 1f)
    }

    private fun selectedKey(u: UseCase) = "selected_${u.id}"
    private fun pendingKey(u: UseCase) = "pending_${u.id}"
    private fun customKey(u: UseCase) = "custom_${u.id}"

    companion object {
        private const val WIFI_ONLY = "wifi_only"
        private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46) // "GGUF"

        /** whisper.cpp's `GGML_FILE_MAGIC` 0x67676d6c, as the little-endian uint32 it writes: "lmgg". */
        private val WHISPER_GGML_MAGIC = byteArrayOf(0x6c, 0x6d, 0x67, 0x67)

        /** True when [header] starts with the GGUF magic. */
        fun isGguf(header: ByteArray): Boolean = header.startsWith(GGUF_MAGIC)

        /** True when [header] starts with whisper.cpp's ggml model magic. */
        fun isWhisperGgml(header: ByteArray): Boolean = header.startsWith(WHISPER_GGML_MAGIC)

        fun matches(format: ModelFormat, header: ByteArray): Boolean = when (format) {
            ModelFormat.GGUF -> isGguf(header)
            ModelFormat.WHISPER_GGML -> isWhisperGgml(header)
        }

        private fun ByteArray.startsWith(magic: ByteArray) = size >= magic.size && magic.indices.all { this[it] == magic[it] }

        private fun InputStream.readNBytesCompat(buf: ByteArray): Int {
            var off = 0
            while (off < buf.size) {
                val n = read(buf, off, buf.size - off)
                if (n < 0) break
                off += n
            }
            return off
        }
    }
}
