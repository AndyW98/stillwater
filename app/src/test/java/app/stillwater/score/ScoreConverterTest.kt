package app.stillwater.score

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ScoreConverterTest {
    private fun twoStaffPage(): GrayImage {
        val w = 400
        val px = IntArray(w * 300) { 255 }
        for (y in listOf(50, 58, 66, 74, 82, 180, 188, 196, 204, 212)) for (x in 20 until 380) px[y * w + x] = 0
        return GrayImage(w, 300, px)
    }

    @Test fun `each line is read with the context of the line before, then converted`() = runBlocking {
        val prompts = mutableListOf<String>()
        val replies = ArrayDeque(listOf(
            "Here is the transcription:\n```abc\nL:1/4\nM:4/4\nK:G\n|G A B c|\n```",
            "d e f g|]",
        ))
        val cropped = mutableListOf<Staff>()
        val converter = ScoreConverter({ _, prompt -> prompts += prompt; replies.removeFirst() }) { _, staff ->
            cropped += staff; byteArrayOf(1)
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
        assertEquals(2, cropped.size)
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
        val reply = ScoreConverter.reader(provider, "m", retryDelaysMs = listOf(1, 1, 1)).read(byteArrayOf(1), "p")
        assertEquals("K:C\nC D|", reply)
        assertEquals(3, calls())
    }

    @Test fun `other failures and too many busy replies stop with the provider's message`() = runBlocking {
        val (rejected, rejectedCalls) = fakeProvider(app.stillwater.ai.provider.AiEvent.Failed("The server rejected the API key"))
        try { ScoreConverter.reader(rejected, "m", listOf(1, 1)).read(byteArrayOf(1), "p"); fail() }
        catch (e: AiProviderException) { assertEquals("The server rejected the API key", e.message) }
        assertEquals(1, rejectedCalls())
        val (busy, busyCalls) = fakeProvider(*Array(3) { app.stillwater.ai.provider.AiEvent.Failed("still busy", retryable = true) })
        try { ScoreConverter.reader(busy, "m", listOf(1, 1)).read(byteArrayOf(1), "p"); fail() }
        catch (e: AiProviderException) { assertEquals("still busy", e.message) }
        assertEquals(3, busyCalls())
    }
}
