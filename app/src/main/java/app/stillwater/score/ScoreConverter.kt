package app.stillwater.score

import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiMessage
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.provider.AiRequest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Reads one line of music from an image (JPEG) and returns the model's reply. A port: the AI connection in the app. */
fun interface ScoreReader {
    suspend fun read(jpeg: ByteArray, prompt: String): String
}

/** A converted score, to review before trusting it. */
data class ScoreDraft(val musicXml: String, val lines: Int, val measures: Int, val notes: Int, val warnings: List<String>)

/**
 * Photo/PDF page → MusicXML draft (#71): finds each staff, asks the [reader] for that line in ABC (carrying key,
 * metre and note length from the line before), converts the ABC with [AbcToMusicXml] and checks it. [crop] turns a
 * staff's band of a page into a JPEG.
 */
class ScoreConverter(
    private val reader: ScoreReader,
    private val crop: (page: GrayImage, staff: Staff) -> ByteArray,
) {
    /**
     * Converts [pageCount] pages, loading each with [loadPage] only while it's read (pages are large).
     * [onProgress] gets 0..1.
     */
    suspend fun convert(
        pageCount: Int,
        title: String,
        loadPage: suspend (index: Int) -> GrayImage,
        onProgress: (Float) -> Unit = {},
    ): ScoreDraft {
        val warnings = mutableListOf<String>()
        val fragments = mutableListOf<String>()
        var context = Context(title = title)
        var lines = 0
        onProgress(0f)
        for (index in 0 until pageCount) {
            currentCoroutineContext().ensureActive()
            val page = loadPage(index)
            val staves = StaffFinder.find(page)
            if (staves.isEmpty()) warnings += "No staff lines were found on page ${index + 1}. A photo may need to be straighter or brighter."
            staves.forEachIndexed { i, staff ->
                currentCoroutineContext().ensureActive()
                val reply = reader.read(crop(page, staff), prompt(context, lines == 0))
                val abc = clean(reply)
                lines++
                if (abc.isBlank()) warnings += "Line $lines came back empty."
                fragments += abc
                context = context.updatedBy(abc)
                onProgress((index + (i + 1f) / staves.size) / pageCount)
            }
            onProgress((index + 1f) / pageCount)
        }
        if (lines == 0) throw AiProviderException("No music was found. Use a clear, level page of printed music.")
        val result = AbcToMusicXml.convert(listOf("T:$title") + fragments)
        return ScoreDraft(result.musicXml, lines, result.measures, result.notes, warnings + result.warnings)
    }

    /** What carries from one line to the next. */
    internal data class Context(val title: String, val key: String? = null, val meter: String? = null, val unit: String? = null) {
        fun updatedBy(abc: String): Context {
            fun field(name: Char) = abc.lines().map(String::trim).lastOrNull { it.startsWith("$name:") }?.substring(2)?.trim()
            return copy(key = field('K') ?: key, meter = field('M') ?: meter, unit = field('L') ?: unit)
        }
    }

    companion object {
        /** The instruction for one line of music. Fixed wording, so results are comparable (#50 research). */
        internal fun prompt(context: Context, first: Boolean): String = buildString {
            append("This image shows one line (staff) of printed sheet music for a single instrument. ")
            append("Transcribe exactly what is printed into ABC notation (version 2.1). ")
            if (first) {
                append("Start with the header fields L:, M: and K: (add clef=bass or clef=alto to K: if the clef isn't treble), ")
                append("then the notes. ")
            } else {
                append("This line continues the previous one, which used ")
                append(listOfNotNull(context.unit?.let { "L:$it" }, context.meter?.let { "M:$it" }, context.key?.let { "K:$it" })
                    .joinToString(", ").ifEmpty { "the default headers" })
                append(". Use the same L:. Write an M: or K: line only if this line changes the metre or key. ")
            }
            append("Keep written pitches, octaves, accidentals, note and rest lengths, ties, triplets, bar lines and repeat signs. ")
            append("Leave out dynamics, articulations, fingerings and text. Do not guess notes that aren't visible. ")
            append("Reply with only the ABC, with no explanation and no code block.")
        }

        /** Strips code fences and any text before the ABC starts. */
        internal fun clean(reply: String): String {
            val lines = reply.lines().filterNot { it.trim().startsWith("```") }
            val start = lines.indexOfFirst { line ->
                val t = line.trim()
                Regex("""^[A-Za-z]:""").containsMatchIn(t) || Regex("""^[|\[(^_=A-Ga-gzxZ]""").containsMatchIn(t) && t.any { it == '|' }
            }
            return if (start < 0) "" else lines.drop(start).joinToString("\n").trim()
        }

        /**
         * A reader backed by an AI connection that can see images. A temporary failure (the provider busy, rate
         * limited or unreachable) is retried after each of [retryDelaysMs]; other failures stop at once.
         */
        fun reader(provider: AiProvider, model: String, retryDelaysMs: List<Long> = listOf(2_000, 6_000, 15_000)) =
            ScoreReader { jpeg, prompt ->
                var attempt = 0
                while (true) {
                    val text = StringBuilder()
                    var failure: AiEvent.Failed? = null
                    provider.chat(AiRequest(model, listOf(AiMessage(AiRole.USER, prompt, images = listOf(jpeg))))).collect { event ->
                        when (event) {
                            is AiEvent.Text -> text.append(event.delta)
                            is AiEvent.Failed -> failure = event
                            else -> Unit
                        }
                    }
                    val failed = failure ?: return@ScoreReader text.toString()
                    if (!failed.retryable || attempt >= retryDelaysMs.size) throw AiProviderException(failed.message)
                    kotlinx.coroutines.delay(retryDelaysMs[attempt++])
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
    }
}
