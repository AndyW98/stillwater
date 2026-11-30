package app.stillwater.ai.speech

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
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
            val selected = selectVoice(engine, voice)
            var started = false
            for (chunk in chunks) {
                val samples = synthesizeCancellable(engine, chunk, selected, speed)
                if (samples.isNotEmpty()) {
                    if (!started) { started = true; onPlaying() }
                    play(samples)
                }
            }
        }
    }

    /**
     * Reads [chunks] as they arrive (a streamed reply) with one engine for the whole read and one synthesis ahead
     * of playback ([speakPipelined]).
     */
    suspend fun speakStream(chunks: Flow<String>, voice: String, speed: Float = 1f, onPlaying: () -> Unit = {}) {
        useEngine { engine ->
            val selected = selectVoice(engine, voice)
            speakPipelined(
                chunks,
                synthesize = { chunk -> synthesizeCancellable(engine, chunk, selected, speed) },
                play = { samples -> if (samples.isNotEmpty()) play(samples) },
                onPlaying = onPlaying,
            )
        }
    }

    private suspend fun selectVoice(engine: TextToSpeechEngine, voice: String): String {
        val voices = withContext(Dispatchers.IO) { engine.voices() }
        return voice.takeIf { it in voices } ?: DEFAULT_KOKORO_VOICE.takeIf { it in voices }
            ?: voices.minOrNull() ?: throw AiProviderException("The speech model has no voices.")
    }

    private suspend fun synthesizeCancellable(engine: TextToSpeechEngine, chunk: String, voice: String, speed: Float) =
        coroutineScope {
            val work = async(Dispatchers.Default) { engine.synthesize(chunk, voice, speed) }
            try {
                work.await()
            } catch (e: CancellationException) {
                engine.stop()
                throw e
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
