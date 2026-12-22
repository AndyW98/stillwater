package app.stillwater.score

import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiMessage
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.provider.AiRequest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.max
import kotlin.math.min

/** Reads music from images (JPEGs, in order) and returns the model's reply. A port: the AI connection in the app. */
fun interface ScoreReader {
    suspend fun read(jpegs: List<ByteArray>, prompt: String): String
}

/** Encodes an image as a JPEG [width] pixels wide (scaled up or down, keeping its shape). */
fun interface ScoreImageEncoder {
    fun jpeg(image: GrayImage, width: Int): ByteArray
}

/** A converted score, to review before trusting it. */
data class ScoreDraft(
    val musicXml: String, val lines: Int, val measures: Int, val notes: Int, val warnings: List<String>,
    /** Where the music is on the pages (#75), also stored inside [musicXml]; null if it couldn't be made. */
    val map: ScoreMap? = null,
    /** How it was made (#120), set by [ScoreConversions]. */
    val provenance: ScoreProvenance? = null,
)

/**
 * Photo/PDF page → MusicXML draft (#71): cleans the page ([PageCleanup]), finds and straightens each staff
 * ([StaffFinder]), asks the [reader] for that line in ABC (carrying key, metre and note length from the line before),
 * converts the ABC with [AbcToMusicXml] and checks it.
 *
 * Each line is sent as two overlapping halves, each scaled to [LINE_WIDTH] pixels, in one request: in the #50 bench
 * that cut note errors on phone photos from about 25% (whole-line crops) to about 6%. A page where no staff is found
 * but there is ink is read whole, rather than failing.
 */
class ScoreConverter(
    private val reader: ScoreReader,
    private val encoder: ScoreImageEncoder,
) {
    /**
     * Converts [pageCount] pages, loading each with [loadPage] only while it's read (pages are large).
     * [onProgress] gets 0..1.
     */
    suspend fun convert(
        pageCount: Int,
        title: String,
        loadPage: suspend (index: Int) -> GrayImage,
        /** The source's own page number for each converted page (a PDF's chosen pages), for the score map. */
        sourcePage: (index: Int) -> Int = { it },
        onProgress: (Float) -> Unit = {},
    ): ScoreDraft {
        val warnings = mutableListOf<String>()
        var layout: StaffLayout? = null
        val staffFragments = mutableListOf<MutableList<String>>()
        val contexts = mutableListOf<Context>()
        var lines = 0
        val mapPages = mutableListOf<MapPage>()
        // Match each transcribed line to its original staff, in the sequence of systems.
        val scans = mutableListOf<MutableList<Pair<Int, LineScan?>>>()

        fun addStaff(slot: Int, abc: String) {
            while (contexts.size <= slot) {
                contexts += Context(title)
                staffFragments.add(mutableListOf())
                scans.add(mutableListOf())
            }
            staffFragments[slot] += abc
            contexts[slot] = contexts[slot].updatedBy(abc)
            lines++
            if (abc.isBlank()) warnings += "Line $lines came back empty."
        }

        onProgress(0f)
        for (index in 0 until pageCount) {
            currentCoroutineContext().ensureActive()
            val page = PageCleanup.normalize(loadPage(index))
            val staves = StaffFinder.find(page)
            val source = sourcePage(index)
            mapPages += MapPage(source, page.width, page.height, staves.map(MapLine::of))
            if (staves.isEmpty()) {
                if (StaffFinder.hasInk(page)) {
                    if (layout?.staffCount?.let { it > 1 } == true) {
                        throw AiProviderException("The staves on page ${index + 1} could not be matched to the earlier systems.")
                    }
                    layout = StaffLayout.SINGLE
                    warnings += "Page ${index + 1}: the staff lines couldn't be found, so the whole page was read at once. Check it closely."
                    val context = contexts.firstOrNull() ?: Context(title)
                    val reply = reader.read(listOf(overview(page)), pagePrompt(context, lines == 0))
                    addStaff(0, clean(reply))
                    scans[0] += source to null
                } else warnings += "No music was found on page ${index + 1}."
            }
            staves.forEachIndexed { i, _ ->
                currentCoroutineContext().ensureActive()
                val askLayout = i == 0 && staves.size > 1
                val current = layout ?: StaffLayout.SINGLE
                val slot = i % current.staffCount
                val context = contexts.getOrNull(slot) ?: Context(title)
                val line = StaffFinder.straighten(page, staves, i)
                val halves = StaffFinder.halves(line).map { encoder.jpeg(it, LINE_WIDTH) }
                val reply = reader.read(
                    if (askLayout) halves + listOf(overview(page, LAYOUT_EDGE)) else halves,
                    prompt(context, staffFragments.getOrNull(slot).isNullOrEmpty(), if (askLayout) staves.size else null),
                )
                if (i == 0) {
                    val declared = if (askLayout) StaffLayout.fromReply(reply, staves.size) else null
                    if (declared != null && layout != null && layout != declared ||
                        staves.size % (declared ?: current).staffCount != 0
                    ) throw AiProviderException("The staff grouping on page ${index + 1} does not match the earlier systems.")
                    if (askLayout && declared == null) {
                        val detail = if (current.staffCount == 1) "the draft reads rows in order" else "the draft uses the earlier grouping"
                        warnings += "Staff grouping could not be confirmed on page ${index + 1}. Check carefully: $detail."
                    }
                    layout = declared ?: current
                }
                addStaff(slot, clean(reply))
                scans[slot] += source to LineScan(source, i, staves[i],
                    ScoreMapper.detect(line, staves[i].gap, StaffFinder.window(staves, i).first))
                onProgress((index + (i + 1f) / staves.size) / pageCount)
            }
            onProgress((index + 1f) / pageCount)
        }
        if (lines == 0) throw AiProviderException("No music was found. Use a clear, level page of printed music.")
        val transcriptions = staffFragments.map { AbcToMusicXml.convert(listOf("T:$title") + it) }
        val grouping = checkNotNull(layout)
        val result = if (grouping.staffCount == 1) transcriptions.single() else assembleStaffScore(transcriptions, grouping)
        val map = runCatching {
            val reference = ScoreMapper.build(mapPages, scans.first(), result.lines.drop(1), MusicXmlScore.parse(result.musicXml))
            var slot = 0
            val staves = grouping.partStaves.flatMapIndexed { part, count ->
                (1..count).mapNotNull { staff ->
                    val index = slot++
                    if (index == 0) return@mapNotNull null
                    val input = transcriptions[index]
                    val staffMap = ScoreMapper.build(mapPages, scans[index], input.lines.drop(1), MusicXmlScore.parse(input.musicXml))
                    MapStaff(part, staff, staffMap.measures.map(MapMeasure::byMeasure))
                }
            }
            reference.copy(staves = staves)
        }.getOrNull()
        val xml = map?.let { ScoreMap.embed(result.musicXml, it) } ?: result.musicXml
        return ScoreDraft(xml, lines, result.measures, result.notes, warnings + result.warnings, map)
    }

    private fun overview(page: GrayImage, edge: Int = PAGE_EDGE): ByteArray =
        encoder.jpeg(page, min(page.width, page.width * edge / max(page.width, page.height)))

    /** What carries from one line to the next. */
    internal data class Context(val title: String, val key: String? = null, val meter: String? = null, val unit: String? = null) {
        fun updatedBy(abc: String): Context {
            fun field(name: Char) = abc.lines().map(String::trim).lastOrNull { it.startsWith("$name:") }?.substring(2)?.trim()
            return copy(key = field('K') ?: key, meter = field('M') ?: meter, unit = field('L') ?: unit)
        }
    }

    companion object {
        /** The instruction for one line of music. Fixed wording, so results are comparable (#50 research). */
        internal fun prompt(context: Context, first: Boolean, layoutStaves: Int? = null): String = buildString {
            append("The first two images show the left and right halves of one line (staff) of printed sheet music for a ")
            append("single instrument, in that order. They overlap slightly: transcribe the line once, without repeating ")
            append("the overlapped notes. Transcribe exactly what is printed into ABC notation (version 2.1). ")
            if (layoutStaves != null) {
                append("The third image is an overview of the page, with $layoutStaves detected staff rows. ")
                append("Use it only to identify the staff grouping. Put one ABC comment before the headers: ")
                append("% SW-LAYOUT single 1 for consecutive single-staff systems; % SW-LAYOUT alternatives 1,1 for ")
                append("explicit alternative lines; % SW-LAYOUT grand 2 for one bracketed grand-staff instrument; ")
                append("% SW-LAYOUT ensemble followed by the staff counts of each instrument in one system (for example 1,2,1); ")
                append("or % SW-LAYOUT unknown when the grouping is unclear or changes on the page. ")
                append("Use braces, part labels and aligned barlines as evidence. Clefs alone do not establish grouping. ")
                append("Return ABC notes only for the cropped staff, never the other staves. ")
            } else append("Transcribe only this cropped staff and keep its complete sequence of bars, including rests. ")
            headersAndRules(context, first)
        }

        /** The instruction for a whole page read at once, when its staves couldn't be found. */
        internal fun pagePrompt(context: Context, first: Boolean): String = buildString {
            append("This image is a page of printed sheet music for a single instrument. Transcribe exactly what is ")
            append("printed, every line in order, into ABC notation (version 2.1). ")
            headersAndRules(context, first)
        }

        private fun StringBuilder.headersAndRules(context: Context, first: Boolean) {
            if (first) {
                append("Start with the header fields L:, M: and K: (add clef=bass or clef=alto to K: if the clef isn't treble), ")
                append("then the notes. ")
            } else {
                append("This staff continues its previous system, which used ")
                append(listOfNotNull(context.unit?.let { "L:$it" }, context.meter?.let { "M:$it" }, context.key?.let { "K:$it" })
                    .joinToString(", ").ifEmpty { "the default headers" })
                append(". Use the same L:. Write an M: or K: line only if this line changes the metre or key. ")
            }
            append("Keep written pitches, octaves, accidentals, note and rest lengths, ties, triplets, bar lines and repeat signs. ")
            append("Leave out dynamics, articulations, fingerings and text. Do not guess notes that aren't visible. ")
            append("Reply with only the ABC, with no explanation and no code block.")
        }

        /** Width each half line is scaled to: Claude's long-edge limit on most models (larger images are shrunk). */
        const val LINE_WIDTH = 1568
        /** Long edge for a whole page read at once. */
        private const val PAGE_EDGE = 2000
        /** The overview is for staff grouping. The detailed halves still carry the notes. */
        private const val LAYOUT_EDGE = 1200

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
        fun reader(
            provider: AiProvider, model: String, retryDelaysMs: List<Long> = listOf(2_000, 6_000, 15_000),
            onRequestId: ((String) -> Unit)? = null,
        ) =
            ScoreReader { jpegs, prompt ->
                var attempt = 0
                while (true) {
                    val text = StringBuilder()
                    var failure: AiEvent.Failed? = null
                    provider.chat(AiRequest(model, listOf(AiMessage(AiRole.USER, prompt, images = jpegs)),
                        trackProviderRequestId = onRequestId != null)).collect { event ->
                        when (event) {
                            is AiEvent.Text -> text.append(event.delta)
                            is AiEvent.Failed -> failure = event
                            is AiEvent.RequestId -> onRequestId?.invoke(event.value)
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
