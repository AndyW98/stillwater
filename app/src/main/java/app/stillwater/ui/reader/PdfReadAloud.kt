package app.stillwater.ui.reader

import app.stillwater.ai.speech.SentenceSpeaker
import app.stillwater.ai.speech.SpeakerSource
import app.stillwater.ai.speech.speechChunks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Whether the reader offers "Read aloud" for a PDF. The one place to tighten it: #65 will limit it to Book files.
 * [aiEnabled] is the AI master switch; [voiceReady] is the Read aloud model being set up.
 */
internal fun pdfReadAloudOffered(aiEnabled: Boolean, voiceReady: Boolean): Boolean = aiEnabled && voiceReady

internal enum class ReadAloudPhase { IDLE, LOADING, PLAYING, PAUSED, NO_TEXT, UNSUPPORTED, FAILED }

/** [page] is 0-based; [sentence] is what is being spoken now. [message] explains NO_TEXT, UNSUPPORTED and FAILED. */
internal data class ReadAloudState(
    val phase: ReadAloudPhase = ReadAloudPhase.IDLE,
    val page: Int = 0,
    val sentence: String = "",
    val speed: Float = 1f,
    val message: String? = null,
) {
    val active get() = phase == ReadAloudPhase.LOADING || phase == ReadAloudPhase.PLAYING || phase == ReadAloudPhase.PAUSED
}

internal const val READ_ALOUD_UNSUPPORTED = "Reading aloud needs Android 15 or later for this PDF"
internal const val READ_ALOUD_NO_TEXT = "This PDF has no text to read (it may be a scan)"

internal val READ_ALOUD_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

/**
 * Reads a PDF aloud from a page onwards, sentence by sentence, on one speech engine for the whole read. The reading
 * position ([ReadAloudState.page]) is independent of where the reader is scrolled. Pausing takes effect at the end
 * of the sentence being spoken. [pageText] is the raw text layer (null: not readable on this device).
 */
internal class PdfReadAloud(
    private val scope: CoroutineScope,
    private val speakers: SpeakerSource,
    private val pageCount: () -> Int,
    private val pageText: suspend (Int) -> String?,
) {
    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    private val paused = MutableStateFlow(false)
    private var job: Job? = null
    private var playing: Job? = null

    @Volatile private var skipTo: Int? = null

    /** Starts reading at [page] (0-based) with [voice], replacing any read in progress. */
    fun start(page: Int, voice: String) {
        val speed = _state.value.speed
        job?.cancel()
        paused.value = false
        skipTo = null
        _state.value = ReadAloudState(ReadAloudPhase.LOADING, page, speed = speed)
        job = scope.launch { read(page, voice) }
    }

    fun stop() {
        job?.cancel()
        job = null
        paused.value = false
        _state.update { it.copy(phase = ReadAloudPhase.IDLE, sentence = "", message = null) }
    }

    fun pause() {
        if (_state.value.phase != ReadAloudPhase.PLAYING) return
        paused.value = true
        _state.update { it.copy(phase = ReadAloudPhase.PAUSED) }
    }

    fun resume() {
        if (_state.value.phase != ReadAloudPhase.PAUSED) return
        paused.value = false
        _state.update { it.copy(phase = ReadAloudPhase.PLAYING) }
    }

    fun toggle() = if (_state.value.phase == ReadAloudPhase.PAUSED) resume() else pause()

    /** Takes effect from the next sentence. */
    fun setSpeed(speed: Float) = _state.update { it.copy(speed = speed) }

    /** Jumps to the start of the next page (stops the current sentence). */
    fun skipToNextPage() {
        val s = _state.value
        if (!s.active) return
        skipTo = s.page + 1
        playing?.cancel()
    }

    private suspend fun read(from: Int, voice: String) {
        try {
            val count = pageCount()
            val first = pageText(from) ?: return fail(ReadAloudPhase.UNSUPPORTED, READ_ALOUD_UNSUPPORTED)
            val repeated = PdfSpeechText.repeatedLines(samplePages(from, count, first))
            val cache = HashMap<Int, List<String>>()
            suspend fun sentences(page: Int): List<String>? {
                if (page >= count) return null
                cache[page]?.let { return it }
                val raw = if (page == from) first else pageText(page) ?: return null
                val cleaned = PdfSpeechText.clean(raw, repeated)
                return speechChunks(cleaned, sentenceLimit = 180).also { cache[page] = it }
            }
            // Skip leading pages without text (blank, pictures); none at all means a scan.
            var page = from
            var current: List<String>? = null
            while (page < count) {
                current = sentences(page)?.takeIf { it.isNotEmpty() }
                if (current != null) break
                page++
            }
            if (current == null) return fail(ReadAloudPhase.NO_TEXT, READ_ALOUD_NO_TEXT)

            speakers.run(voice) { speaker ->
                var pageSentences: List<String>? = current
                while (pageSentences != null) {
                    readPage(speaker, page, pageSentences)
                    val next = skipTo.also { skipTo = null } ?: (page + 1)
                    page = next
                    pageSentences = null
                    while (page < count) {
                        pageSentences = sentences(page)?.takeIf { it.isNotEmpty() }
                        if (pageSentences != null) break
                        page++
                    }
                }
            }
            _state.update { it.copy(phase = ReadAloudPhase.IDLE, sentence = "") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(ReadAloudPhase.FAILED, e.message ?: "Couldn't read this PDF aloud.")
        }
    }

    private suspend fun readPage(speaker: SentenceSpeaker, page: Int, sentences: List<String>) = coroutineScope {
        var ahead: Deferred<FloatArray>? = null
        try {
            var i = 0
            while (i < sentences.size && skipTo == null) {
                paused.first { !it }
                if (skipTo != null) break
                _state.update { it.copy(phase = ReadAloudPhase.PLAYING, page = page, sentence = sentences[i], message = null) }
                val speed = _state.value.speed
                val samples = (ahead ?: async { speaker.synthesize(sentences[i], speed) }).await()
                ahead = if (i + 1 < sentences.size && skipTo == null) {
                    val nextSpeed = _state.value.speed
                    async { speaker.synthesize(sentences[i + 1], nextSpeed) }
                } else null
                if (skipTo != null) break
                val play = launch { speaker.play(samples) }
                playing = play
                play.join() // a skip cancels only this child
                i++
            }
        } finally {
            ahead?.cancel()
            playing = null
        }
    }

    /** Up to [SAMPLE_PAGES] pages spread over the book, for spotting running headers and footers. */
    private suspend fun samplePages(from: Int, count: Int, first: String): List<String> {
        val span = count - from
        if (span <= 1) return listOf(first)
        val step = maxOf(1, span / SAMPLE_PAGES)
        return buildList {
            add(first)
            var p = from + step
            while (p < count && size < SAMPLE_PAGES) {
                pageText(p)?.let(::add)
                p += step
            }
        }
    }

    private fun fail(phase: ReadAloudPhase, message: String) {
        _state.update { it.copy(phase = phase, sentence = "", message = message) }
    }

    private companion object {
        const val SAMPLE_PAGES = 10
    }
}
