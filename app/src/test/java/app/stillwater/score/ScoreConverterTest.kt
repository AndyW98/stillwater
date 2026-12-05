package app.stillwater.score

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ScoreConverterTest {
    private fun twoStaffPage(): GrayImage = staffPage(2)

    private fun staffPage(staves: Int): GrayImage {
        val w = 400
        val h = 130 * staves + 40
        val px = IntArray(w * h) { 255 }
        for (row in 0 until staves) {
            for (line in 0 until 5) {
                val y = 50 + row * 130 + line * 8
                for (x in 20 until 380) px[y * w + x] = 0
            }
        }
        return GrayImage(w, h, px)
    }

    @Test fun `each line is read with the context of the line before, then converted`() = runBlocking {
        val prompts = mutableListOf<String>()
        val replies = ArrayDeque(listOf(
            "Here is the transcription:\n```abc\n% SW-LAYOUT single 1\nL:1/4\nM:4/4\nK:G\n|G A B c|\n```",
            "d e f g|]",
        ))
        val encoded = mutableListOf<Int>()
        val sent = mutableListOf<Int>()
        val converter = ScoreConverter({ jpegs, prompt -> sent += jpegs.size; prompts += prompt; replies.removeFirst() }) { _, width ->
            encoded += width; byteArrayOf(1)
        }
        val progress = mutableListOf<Float>()
        val draft = converter.convert(1, "Etude", { twoStaffPage() }) { progress += it }
        assertEquals(2, draft.lines)
        assertEquals(2, draft.measures)
        assertEquals(8, draft.notes)
        assertTrue(draft.warnings.toString(), draft.warnings.isEmpty())
        assertTrue(draft.musicXml.contains("<work-title>Etude</work-title>"))
        assertTrue(prompts[0].contains("Start with the header fields"))
        assertTrue(prompts[1], prompts[1].contains("L:1/4, M:4/4, K:G"))
        assertEquals(listOf(0f, .5f, 1f, 1f), progress)
        assertEquals("the overview accompanies the first staff in the same request", listOf(3, 2), sent)
        assertEquals(List(4) { ScoreConverter.LINE_WIDTH }, encoded.take(2) + encoded.takeLast(2))
        assertTrue(prompts[0].contains("left and right halves"))
    }

    @Test fun `alternative lines remain separate and aligned over successive pages`() = runBlocking {
        val requests = mutableListOf<Int>()
        val prompts = mutableListOf<String>()
        val answers = ArrayDeque(listOf(
            "% SW-LAYOUT alternatives 1,1\nL:1/4\nM:4/4\nK:C\n|:C D E F|",
            "L:1/4\nM:4/4\nK:F clef=bass\n|:C, D, E, F,|",
            "% SW-LAYOUT alternatives 1,1\nG A B c:|",
            "G, A, B, c,:|",
        ))
        val converter = ScoreConverter({ images, prompt ->
            requests += images.size; prompts += prompt; answers.removeFirst()
        }) { _, _ -> byteArrayOf(1) }

        val draft = converter.convert(2, "Duet", { twoStaffPage() })
        val score = MusicXmlScore.parse(draft.musicXml)
        assertEquals(listOf(3, 2, 3, 2), requests)
        assertEquals(2, draft.measures)
        assertEquals(listOf("Top staff", "Bottom staff"), score.practiceScore().choices.map { it.label })
        assertEquals(listOf(60, 62, 64, 65, 67, 69, 71, 72), ScorePlayback.events(score, 120).map { it.midi })
        val bottom = PracticeVoice(1, "1")
        val lower = ScorePlayback.plan(score, 120, countIn = false, metronome = false, repeats = false, voice = bottom)
        val bottomPitches = listOf(48, 50, 52, 53, 55, 57, 58, 60)
        assertEquals(bottomPitches, lower.tones.map { it.midi })
        assertEquals(lower.tones, ScorePlayback.plan(
            score, 120, countIn = false, metronome = false, repeats = false, voice = bottom, accompaniment = true,
        ).tones)
        val practice = ScorePlayback.plan(
            score, 120, fromMeasure = 1, fromOnset = 0.25, countIn = false, metronome = false,
            loop = LoopRange(0, 1), voice = bottom,
        )
        assertEquals(1 to 0.25, practice.positionAt(0L))
        assertEquals(57, practice.tones.first().midi)
        assertTrue(practice.loops)
        assertTrue(practice.tones.all { it.midi in bottomPitches })
        val map = checkNotNull(draft.map)
        assertEquals(listOf(0, 1), map.measures.map { it.page })
        assertEquals(listOf(1, 1), map.staves.single().measures.map { it.line })
        val followsBottom = PlayAlong(map, score).forStaff(part = 1, staff = 1, noteTracking = false)
        assertEquals(1, followsBottom.lineOf(0))
        assertEquals(1, followsBottom.pageOf(1))
        assertTrue(prompts.last().contains("K:F clef=bass"))
    }

    @Test fun `one piano system makes one MusicXML part with simultaneous numbered staves`() = runBlocking {
        val answers = ArrayDeque(listOf(
            "% SW-LAYOUT grand 2\nL:1/4\nM:4/4\nK:C\nC D E F|",
            "L:1/4\nM:4/4\nK:C clef=bass\nC, D, E, F,|",
        ))
        val converter = ScoreConverter({ _, _ -> answers.removeFirst() }) { _, _ -> byteArrayOf(1) }
        val draft = converter.convert(1, "Piano", { twoStaffPage() })
        assertTrue(draft.musicXml.contains("<staves>2</staves>"))
        assertTrue(draft.musicXml.contains("<backup><duration>192</duration></backup>"))
        assertTrue(draft.musicXml.contains("<staff>2</staff>"))
        val score = MusicXmlScore.parse(draft.musicXml)
        assertEquals(listOf(60, 48), ScorePlayback.events(score, 120).filter { it.startMs == 0L }.map { it.midi })
    }

    @Test fun `an ensemble with one single staff and one paired instrument plays every named part`() = runBlocking {
        val answers = ArrayDeque(listOf(
            "% SW-LAYOUT ensemble 1,2\nL:1/4\nM:4/4\nK:C\nC4|",
            "L:1/4\nM:4/4\nK:C\nE4|",
            "L:1/4\nM:4/4\nK:C clef=bass\nG,4|",
        ))
        val converter = ScoreConverter({ _, _ -> answers.removeFirst() }) { _, _ -> byteArrayOf(1) }
        val draft = converter.convert(1, "Trio", { staffPage(3) })
        val score = MusicXmlScore.parse(draft.musicXml)
        assertEquals(listOf(60, 64, 55), ScorePlayback.events(score, 120).map { it.midi })
        assertEquals(1, draft.measures)
    }

    @Test fun `ambiguous grouping is reported and conflicting bars fail conversion`() = runBlocking {
        val unknown = ScoreConverter({ _, _ -> "L:1/4\nM:4/4\nK:C\nC4|" }) { _, _ -> byteArrayOf(1) }
        val draft = unknown.convert(1, "Unclear score", { twoStaffPage() })
        assertTrue(draft.warnings.any { it.contains("Staff grouping could not be confirmed") })
        val answers = ArrayDeque(listOf(
            "% SW-LAYOUT alternatives 1,1\nL:1/4\nM:4/4\nK:C\nC4|",
            "L:1/4\nM:4/4\nK:C\nC4|D4|",
        ))
        val misaligned = ScoreConverter({ _, _ -> answers.removeFirst() }) { _, _ -> byteArrayOf(1) }
        try {
            misaligned.convert(1, "Misaligned", { twoStaffPage() })
            fail("Expected incompatible staff durations to fail")
        } catch (e: AiProviderException) {
            assertTrue(e.message!!.contains("bars did not align"))
        }
    }

    @Test fun `a page without staff lines is refused with advice`() = runBlocking {
        val converter = ScoreConverter({ _, _ -> fail(); "" }) { _, _ -> ByteArray(0) }
        try {
            converter.convert(2, "x", { GrayImage(10, 10, IntArray(100) { 255 }) })
            fail()
        } catch (e: AiProviderException) {
            assertTrue(e.message!!.contains("No music was found"))
        }
    }

    @Test fun `a page with music but no findable staves is read whole, with a warning`() = runBlocking {
        // Ink, but no five-line staves: scattered blobs.
        val w = 300
        val px = IntArray(w * 200) { 255 }
        for (b in 0 until 20) for (y in 40 + b * 7 until 44 + b * 7) for (x in 20 + b * 12 until 28 + b * 12) px[y * w + x] = 0
        val prompts = mutableListOf<String>()
        val converter = ScoreConverter({ jpegs, prompt -> assertEquals(1, jpegs.size); prompts += prompt; "L:1/4\nM:4/4\nK:C\n|C D E F|" }) { _, _ -> byteArrayOf(1) }
        val draft = converter.convert(1, "Page", { GrayImage(w, 200, px) })
        assertEquals(1, draft.lines)
        assertTrue(prompts.single().contains("every line in order"))
        assertTrue(draft.warnings.toString(), draft.warnings.any { it.contains("whole page was read") })
    }

    @Test fun `replies are cleaned of fences and chatter`() {
        assertEquals("K:C\nC D|", ScoreConverter.clean("Sure!\n```\nK:C\nC D|\n```"))
        assertEquals("", ScoreConverter.clean("I can't read this image."))
    }

    private fun fakeProvider(vararg replies: app.stillwater.ai.provider.AiEvent): Pair<app.stillwater.ai.provider.AiProvider, () -> Int> {
        var calls = 0
        val queue = ArrayDeque(replies.toList())
        val provider = object : app.stillwater.ai.provider.AiProvider {
            override suspend fun listModels() = emptyList<String>()
            override fun chat(request: app.stillwater.ai.provider.AiRequest) =
                kotlinx.coroutines.flow.flowOf(queue.removeFirst().also { calls++ }, app.stillwater.ai.provider.AiEvent.Done)
        }
        return provider to { calls }
    }

    @Test fun `a busy provider is retried until it answers`() = runBlocking {
        val (provider, calls) = fakeProvider(
            app.stillwater.ai.provider.AiEvent.Failed("busy", retryable = true),
            app.stillwater.ai.provider.AiEvent.Failed("busy", retryable = true),
            app.stillwater.ai.provider.AiEvent.Text("K:C\nC D|"),
        )
        val reply = ScoreConverter.reader(provider, "m", retryDelaysMs = listOf(1, 1, 1)).read(listOf(byteArrayOf(1)), "p")
        assertEquals("K:C\nC D|", reply)
        assertEquals(3, calls())
    }

    @Test fun `other failures and too many busy replies stop with the provider's message`() = runBlocking {
        val (rejected, rejectedCalls) = fakeProvider(app.stillwater.ai.provider.AiEvent.Failed("The server rejected the API key"))
        try { ScoreConverter.reader(rejected, "m", listOf(1, 1)).read(listOf(byteArrayOf(1)), "p"); fail() }
        catch (e: AiProviderException) { assertEquals("The server rejected the API key", e.message) }
        assertEquals(1, rejectedCalls())
        val (busy, busyCalls) = fakeProvider(*Array(3) { app.stillwater.ai.provider.AiEvent.Failed("still busy", retryable = true) })
        try { ScoreConverter.reader(busy, "m", listOf(1, 1)).read(listOf(byteArrayOf(1)), "p"); fail() }
        catch (e: AiProviderException) { assertEquals("still busy", e.message) }
        assertEquals(3, busyCalls())
    }
}
