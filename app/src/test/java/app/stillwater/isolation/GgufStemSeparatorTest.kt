package app.stillwater.isolation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GgufStemSeparatorTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Returns left * 0.5 on the left channel and right * 0.25 on the right one, and records calls. */
    private class FakeModel(val stems: Int = 53, val rate: Int = 44_100) : StemModel {
        var lastStem = -1
        var lastInput: FloatArray? = null
        var closed = 0
        @Volatile var cancelled = false
        var block: CountDownLatch? = null
        val entered = CompletableDeferred<Unit>()

        override fun stemCount() = stems
        override fun sampleRate() = rate
        override fun separate(stereoInterleaved: FloatArray, stem: Int): FloatArray {
            lastStem = stem
            lastInput = stereoInterleaved
            entered.complete(Unit)
            block?.let { latch ->
                while (!cancelled) latch.await(10, TimeUnit.MILLISECONDS)
                throw IOException("Separation cancelled")
            }
            return FloatArray(stereoInterleaved.size) { i -> stereoInterleaved[i] * if (i % 2 == 0) 0.5f else 0.25f }
        }
        override fun cancel() { cancelled = true }
        override fun close() { closed++ }
    }

    private fun modelFile() = tmp.newFile("model.gguf")

    private val openedStems = ArrayList<Int>()

    private fun separator(model: FakeModel, file: java.io.File = modelFile()): Pair<GgufStemSeparator, () -> Int> {
        var opens = 0
        return GgufStemSeparator(file, threads = 2) { _, threads, stem ->
            assertEquals(2, threads)
            opens++
            openedStems += stem
            model
        } to { opens }
    }

    @Test fun `works on 20 s windows at 44_1 kHz with 2 s overlap and is a real separator`() {
        val s = GgufStemSeparator(tmp.root.resolve("absent.gguf"))
        assertEquals(44_100, s.sampleRate)
        assertEquals(20, s.chunkSeconds)
        assertEquals(2, s.overlapSeconds)
        assertFalse(s.isPlaceholder)
    }

    @Test fun `duplicates mono to stereo, separates the chosen stem and averages back to mono`() = runBlocking {
        val model = FakeModel()
        val (s, opens) = separator(model)
        s.prepare(PartQuery.Instrument("Bass clarinet"))
        val out = s.separate(floatArrayOf(1f, -0.5f, 0.2f))
        assertEquals(10, model.lastStem)
        assertArrayEquals(floatArrayOf(1f, 1f, -0.5f, -0.5f, 0.2f, 0.2f), model.lastInput, 0f)
        assertArrayEquals(floatArrayOf(0.375f, -0.1875f, 0.075f), out, 1e-6f)
        s.prepare(PartQuery.Instrument("bass clarinet"))
        assertEquals("the same instrument keeps the loaded model", 1, opens())
        s.prepare(PartQuery.Instrument("flute"))
        s.separate(floatArrayOf(0f))
        assertEquals(17, model.lastStem)
        assertEquals("another instrument reloads with only its weights", listOf(10, 17), openedStems)
        assertEquals(1, model.closed)
    }

    @Test fun `the work key follows the model file`() {
        val file = modelFile().apply { writeText("a") }
        val s = GgufStemSeparator(file)
        val before = s.modelKey
        file.writeText("abc")
        assertFalse(before == s.modelKey)
    }

    @Test fun `an instrument the model doesn't know fails with a clear message before loading`() = runBlocking {
        val model = FakeModel()
        val (s, opens) = separator(model)
        try {
            s.prepare(PartQuery.Instrument("Theremin"))
            fail("expected a failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!, e.message!!.contains("Theremin"))
        }
        assertEquals(0, opens())
    }

    @Test fun `a missing model file fails with an IOException`() = runBlocking {
        val (s, opens) = separator(FakeModel(), tmp.root.resolve("missing.gguf"))
        try {
            s.prepare(PartQuery.Instrument("Clarinet"))
            fail("expected a failure")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("missing"))
        }
        assertEquals(0, opens())
    }

    @Test fun `a model with the wrong stems or rate is rejected and closed`() = runBlocking {
        for (model in listOf(FakeModel(stems = 4), FakeModel(rate = 48_000))) {
            val (s, _) = separator(model, tmp.newFile())
            try {
                s.prepare(PartQuery.Instrument("Clarinet"))
                fail("expected a failure")
            } catch (_: IllegalStateException) {
            }
            assertEquals(1, model.closed)
        }
    }

    @Test fun `close frees the model once and separate needs prepare`() = runBlocking {
        val model = FakeModel()
        val (s, _) = separator(model)
        try {
            s.separate(floatArrayOf(0f))
            fail("expected a failure")
        } catch (_: IllegalStateException) {
        }
        s.prepare(PartQuery.Instrument("Oboe"))
        s.close()
        s.close()
        assertEquals(1, model.closed)
    }

    @Test fun `cancelling the job cancels the running native call`() = runBlocking {
        val model = FakeModel().apply { block = CountDownLatch(1) }
        val (s, _) = separator(model)
        s.prepare(PartQuery.Instrument("Clarinet"))
        val job = async(Dispatchers.Default) { s.separate(FloatArray(8)) }
        withTimeout(10_000) { model.entered.await() }
        job.cancel()
        try {
            withTimeout(10_000) { job.await() }
            fail("expected cancellation")
        } catch (_: CancellationException) {
        }
        assertTrue(model.cancelled)
    }
}
