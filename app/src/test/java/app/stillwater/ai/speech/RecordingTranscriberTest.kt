package app.stillwater.ai.speech

import app.stillwater.isolation.AudioCodec
import app.stillwater.isolation.InsufficientSpaceException
import app.stillwater.isolation.Pcm16
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordingTranscriberTest {
    @get:Rule val tmp = TemporaryFolder()

    /** [seconds] of audio at 16 kHz; [silentFrom] onwards is silence. */
    private class FakeCodec(val seconds: Int, val silentFrom: Int = Int.MAX_VALUE) : AudioCodec {
        var decoded = 0
        override suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long {
            decoded++
            val n = seconds * sampleRate
            val samples = FloatArray(n) { i -> if (i / sampleRate >= silentFrom) 0f else 0.1f }
            out.writeBytes(Pcm16.encode(samples))
            return n.toLong()
        }
        override suspend fun encodeAac(pcm: File, sampleRate: Int, out: File) = error("unused")
    }

    /** One segment per call, "chunk <n>", at 1 s into the chunk; can fail on a given call. */
    private class FakeEngine(val failOn: Int = -1) : SpeechToText {
        val calls = mutableListOf<Pair<Int, String?>>()
        override fun transcribe(pcm16kMono: FloatArray, language: String?, prompt: String?): List<TranscriptSegment> {
            calls += pcm16kMono.size to prompt
            if (calls.size == failOn) throw java.io.IOException("stopped")
            return listOf(TranscriptSegment(1_000, 2_000, "chunk ${calls.size}"))
        }
        override fun cancel() = Unit
        override fun close() = Unit
    }

    @Test fun `chunks are 30 s and a short tail joins the one before`() {
        assertEquals(listOf(0L until 30L, 30L until 60L, 60L until 65L), transcriptionChunks(65, 30, 5))
        assertEquals(listOf(0L until 30L, 30L..62L), transcriptionChunks(63, 30, 5))
        assertEquals(listOf(0L until 3L), transcriptionChunks(3, 30, 5))
        assertEquals(emptyList<LongRange>(), transcriptionChunks(0, 30, 5))
    }

    @Test fun `segments survive a round trip through the work folder`() {
        val segments = listOf(TranscriptSegment(0, 10, "a\tb\nc"), TranscriptSegment(10, 20, ""))
        assertEquals(listOf(TranscriptSegment(0, 10, "a b c"), TranscriptSegment(10, 20, "")), decodeSegments(encodeSegments(segments)))
        assertTrue(isSilent(FloatArray(10)))
        assertFalse(isSilent(floatArrayOf(0f, 0.2f)))
    }

    @Test fun `each chunk is transcribed once with times from the start of the recording`() = runBlocking {
        val engine = FakeEngine()
        val progress = mutableListOf<Float>()
        val segments = RecordingTranscriber(FakeCodec(65), engine, tmp.newFolder("w")).run("file:///r.m4a", 65_000) { progress += it }
        assertEquals(listOf(480_000, 480_000, 80_000), engine.calls.map { it.first })
        assertEquals(listOf(null, null, null), engine.calls.map { it.second })
        assertEquals(listOf(1_000L, 31_000L, 61_000L), segments.map { it.startMs })
        assertEquals(listOf("chunk 1", "chunk 2", "chunk 3"), segments.map { it.text })
        assertEquals(1f, progress.last())
    }

    @Test fun `silent chunks are skipped`() = runBlocking {
        val engine = FakeEngine()
        val segments = RecordingTranscriber(FakeCodec(60, silentFrom = 30), engine, tmp.newFolder("w")).run("file:///r.m4a") {}
        assertEquals(1, engine.calls.size)
        assertEquals(listOf("chunk 1"), segments.map { it.text })
    }

    @Test fun `a rerun resumes after the finished chunks, primed with the text before`() = runBlocking {
        val dir = tmp.newFolder("w")
        val codec = FakeCodec(90)
        try {
            RecordingTranscriber(codec, FakeEngine(failOn = 2), dir).run("file:///r.m4a") {}
            fail("expected the engine to fail")
        } catch (_: java.io.IOException) {
        }
        assertTrue(File(dir, "seg-0.tsv").exists())
        val engine = FakeEngine()
        val segments = RecordingTranscriber(codec, engine, dir).run("file:///r.m4a") {}
        assertEquals(1, codec.decoded) // the decoded input was kept
        assertEquals(listOf("chunk 1" as String?, null), engine.calls.map { it.second })
        assertEquals(listOf(1_000L, 31_000L, 61_000L), segments.map { it.startMs })
    }

    @Test fun `too little space stops before decoding`() = runBlocking {
        val codec = FakeCodec(10)
        try {
            RecordingTranscriber(codec, FakeEngine(), tmp.newFolder("w"), freeBytes = { 1_000L }).run("file:///r.m4a", 3_600_000) {}
            fail("expected a space error")
        } catch (e: InsufficientSpaceException) {
            assertTrue(e.message!!.startsWith("Not enough space: transcribing"))
        }
        assertEquals(0, codec.decoded)
    }
}
