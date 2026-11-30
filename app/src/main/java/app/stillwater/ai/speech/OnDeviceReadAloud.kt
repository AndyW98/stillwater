package app.stillwater.ai.speech

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.io.IOException

internal interface TextToSpeechEngine : AutoCloseable {
    fun stop()
    fun voices(): List<String>
    fun synthesize(text: String, voice: String, speed: Float): FloatArray
}

internal const val DEFAULT_KOKORO_VOICE = "af_heart"
internal const val KOKORO_SAMPLE_RATE = 24_000

/** The engine belongs to one read session and is always closed, even if cancelled during load. */
internal class OnDeviceReadAloud(
    private val open: () -> TextToSpeechEngine,
    private val play: suspend (FloatArray) -> Unit = ::playKokoroPcm,
) {
    private val session = Mutex()

    suspend fun voices(): List<String> = useEngine { it.voices().sorted() }

    /** [onPlaying] is called once, when the first audio is about to play (loading and synthesis are done). */
    suspend fun speak(text: String, voice: String, speed: Float = 1f, onPlaying: () -> Unit = {}) {
        val chunks = withContext(Dispatchers.Default) { speechChunks(text, sentenceLimit = 180) }
        if (chunks.isEmpty()) return
        useEngine { engine ->
            val voices = withContext(Dispatchers.IO) { engine.voices() }
            val selected = voice.takeIf { it in voices } ?: DEFAULT_KOKORO_VOICE.takeIf { it in voices }
                ?: voices.minOrNull() ?: throw AiProviderException("The speech model has no voices.")
            var started = false
            for (chunk in chunks) {
                val samples = coroutineScope {
                    val work = async(Dispatchers.Default) { engine.synthesize(chunk, selected, speed) }
                    try {
                        work.await()
                    } catch (e: CancellationException) {
                        engine.stop()
                        throw e
                    }
                }
                if (samples.isNotEmpty()) {
                    if (!started) { started = true; onPlaying() }
                    play(samples)
                }
            }
        }
    }

    private suspend fun <T> useEngine(block: suspend (TextToSpeechEngine) -> T): T {
        session.lock()
        var opened: TextToSpeechEngine? = null
        try {
            withContext(Dispatchers.IO) { opened = open() }
            return block(checkNotNull(opened))
        } catch (e: IOException) {
            throw AiProviderException(e.message ?: "Couldn't read aloud on this device.")
        } finally {
            try {
                opened?.let { engine -> withContext(NonCancellable + Dispatchers.IO) { engine.close() } }
            } finally {
                session.unlock()
            }
        }
    }
}
