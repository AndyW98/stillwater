package app.stillwater.ui.reader

import app.stillwater.ai.speech.SentenceSpeaker
import app.stillwater.ai.speech.SpeakerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.IdentityHashMap

@OptIn(ExperimentalCoroutinesApi::class)
class PdfReadAloudTest {
    private val dispatcher = StandardTestDispatcher()

    /** Each sentence "plays" for a virtual second; records what was synthesized, played and in what voice and speed. */
    private class FakeSpeech : SpeakerSource {
        val spoken = mutableListOf<String>()
        val speeds = mutableListOf<Float>()
        var voice: String? = null
        var opened = 0
        var closed = 0
        private val texts = IdentityHashMap<FloatArray, String>()

        override suspend fun run(voice: String, block: suspend (SentenceSpeaker) -> Unit) {
            opened++
            this.voice = voice
            try {
                block(object : SentenceSpeaker {
                    override suspend fun synthesize(text: String, speed: Float) = FloatArray(1).also { texts[it] = text; speeds += speed }
                    override suspend fun play(samples: FloatArray) { spoken += texts.getValue(samples); delay(1_000) }
                })
            } finally {
                closed++
            }
        }
    }

    private fun TestScope.reader(
        speech: FakeSpeech,
        pages: List<String>?,
        asked: MutableList<Int> = mutableListOf(),
    ) = PdfReadAloud(
        CoroutineScope(dispatcher), speech, pageCount = { pages?.size ?: 3 },
        pageText = { i -> asked += i; pages?.get(i) },
    )

    @Test fun `reads from the chosen page to the end, page after page, then goes idle`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("Skipped page. Not read.", "Page two one. Page two two.", "Page three."))
        r.start(1, "af_heart")
        advanceUntilIdle()
        assertEquals(listOf("Page two one.", "Page two two.", "Page three."), speech.spoken)
        assertEquals("af_heart", speech.voice)
        assertEquals(ReadAloudPhase.IDLE, r.state.value.phase)
        assertEquals(1, speech.closed)
    }

    @Test fun `shows the sentence and page being read`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("One. Two.", "Three."))
        r.start(0, "v")
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(ReadAloudPhase.PLAYING, r.state.value.phase)
        assertEquals("Two.", r.state.value.sentence)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, r.state.value.page)
        assertEquals("Three.", r.state.value.sentence)
        r.stop()
        advanceUntilIdle()
    }

    @Test fun `pause holds the next sentence until resumed`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("One. Two. Three."))
        r.start(0, "v")
        runCurrent()
        r.pause()
        assertEquals(ReadAloudPhase.PAUSED, r.state.value.phase)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf("One."), speech.spoken)
        r.resume()
        advanceUntilIdle()
        assertEquals(listOf("One.", "Two.", "Three."), speech.spoken)
    }

    @Test fun `next page skips the rest of this one`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("A one. A two. A three.", "B one."))
        r.start(0, "v")
        advanceTimeBy(500)
        runCurrent()
        r.skipToNextPage()
        advanceUntilIdle()
        assertEquals(listOf("A one.", "B one."), speech.spoken)
        assertEquals(ReadAloudPhase.IDLE, r.state.value.phase)
    }

    @Test fun `next page on the last page ends the read`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("Only one. Only two."))
        r.start(0, "v")
        advanceTimeBy(500)
        runCurrent()
        r.skipToNextPage()
        advanceUntilIdle()
        assertEquals(listOf("Only one."), speech.spoken)
        assertEquals(ReadAloudPhase.IDLE, r.state.value.phase)
    }

    @Test fun `a speed change applies from the next sentence`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("One. Two. Three."))
        r.start(0, "v")
        runCurrent()
        r.setSpeed(1.5f)
        advanceUntilIdle()
        assertEquals(1.5f, speech.speeds.last(), 0f)
        assertEquals(1f, speech.speeds.first(), 0f)
        assertEquals(1.5f, r.state.value.speed, 0f)
    }

    @Test fun `stop ends the read and closes the engine`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("One. Two. Three."))
        r.start(0, "v")
        runCurrent()
        r.stop()
        advanceUntilIdle()
        assertEquals(listOf("One."), speech.spoken)
        assertEquals(ReadAloudPhase.IDLE, r.state.value.phase)
        assertEquals(speech.opened, speech.closed)
        assertFalse(r.state.value.active)
    }

    @Test fun `pages without text are passed over`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("", "  \n12\n", "Real words here."))
        r.start(0, "v")
        advanceUntilIdle()
        assertEquals(listOf("Real words here."), speech.spoken)
    }

    @Test fun `a PDF with no text at all says so and never starts the engine`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, listOf("", "", ""))
        r.start(0, "v")
        advanceUntilIdle()
        assertEquals(ReadAloudPhase.NO_TEXT, r.state.value.phase)
        assertEquals(READ_ALOUD_NO_TEXT, r.state.value.message)
        assertEquals(0, speech.opened)
    }

    @Test fun `an old Android without text layers says which version is needed`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val r = reader(speech, pages = null)
        r.start(0, "v")
        advanceUntilIdle()
        assertEquals(ReadAloudPhase.UNSUPPORTED, r.state.value.phase)
        assertEquals("Reading aloud needs Android 15 or later for this PDF", r.state.value.message)
        assertEquals(0, speech.opened)
    }

    @Test fun `an engine failure is shown instead of crashing`() = runTest(dispatcher) {
        val failing = SpeakerSource { _, _ -> throw java.io.IOException("Set up Read aloud in Settings → AI first") }
        val r = PdfReadAloud(CoroutineScope(dispatcher), failing, pageCount = { 1 }, pageText = { "Hello there." })
        r.start(0, "v")
        advanceUntilIdle()
        assertEquals(ReadAloudPhase.FAILED, r.state.value.phase)
        assertEquals("Set up Read aloud in Settings → AI first", r.state.value.message)
    }

    @Test fun `running headers and page numbers are not spoken`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val animals = listOf("ant", "bee", "cat", "dog", "eel", "fox")
        val pages = (1..6).map { "THE BOOK $it\nOne ${animals[it - 1]}.\nTwo ${animals[it - 1]}.\nThree ${animals[it - 1]}.\nFour ${animals[it - 1]}.\n$it" }
        val r = reader(speech, pages)
        r.start(0, "v")
        advanceUntilIdle()
        assertEquals(animals.flatMap { a -> listOf("One $a.", "Two $a.", "Three $a.", "Four $a.") }, speech.spoken)
    }

    @Test fun `only the pages needed are fetched up front, not the whole book`() = runTest(dispatcher) {
        val speech = FakeSpeech()
        val asked = mutableListOf<Int>()
        val pages = List(400) { "Top $it a.\nPage $it text.\nMiddle $it.\nBottom $it a.\nEnd $it." }
        val r = reader(speech, pages, asked)
        r.start(0, "v")
        advanceTimeBy(500)
        runCurrent()
        assertTrue("asked ${asked.size} pages", asked.size < 30)
        r.stop()
        advanceUntilIdle()
    }

    @Test fun `read aloud is offered only with AI on and the voice set up`() {
        assertTrue(pdfReadAloudOffered(aiEnabled = true, voiceReady = true))
        assertFalse(pdfReadAloudOffered(aiEnabled = false, voiceReady = true))
        assertFalse(pdfReadAloudOffered(aiEnabled = true, voiceReady = false))
    }
}
