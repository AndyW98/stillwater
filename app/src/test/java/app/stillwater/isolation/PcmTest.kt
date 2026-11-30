package app.stillwater.isolation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmTest {
    @Test
    fun `resampling keeps a 440 Hz tone's frequency and length`() {
        val input = FloatArray(44_100) { sin(2.0 * PI * 440.0 * it / 44_100.0).toFloat() }
        val out = Resampler.linear(input, 44_100, 32_000)
        assertEquals(32_000, out.size)
        var crossings = 0
        for (i in 1 until out.size) if ((out[i - 1] < 0f) != (out[i] < 0f)) crossings++
        assertTrue("zero crossings: $crossings", abs(crossings - 880) <= 2)
    }

    @Test
    fun `same rate returns the input unchanged`() {
        val input = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertSame(input, Resampler.linear(input, 32_000, 32_000))
    }

    @Test
    fun `chunk plan covers the signal with overlaps`() {
        val plan = ChunkPlan(25L * 32_000, 320_000, 32_000)
        assertEquals(listOf(0L..351_999L, 320_000L..671_999L, 640_000L..799_999L), plan.chunks)
    }

    @Test
    fun `a signal shorter than one chunk is one chunk`() {
        assertEquals(listOf(0L..999L), ChunkPlan(1000, 320_000, 32_000).chunks)
    }

    @Test
    fun `a tail inside the last overlap adds no chunk`() {
        assertEquals(1, ChunkPlan(330_000, 320_000, 32_000).chunks.size)
    }

    @Test
    fun `pass-through chunks stitch back to the input`() {
        val input = FloatArray(25 * 32_000).also { a -> val r = Random(7); for (i in a.indices) a[i] = r.nextFloat() * 2f - 1f }
        val plan = ChunkPlan(input.size.toLong(), 320_000, 32_000)
        val result = ArrayList<FloatArray>()
        crossfade(plan, { i -> val r = plan.chunks[i]; input.copyOfRange(r.first.toInt(), r.last.toInt() + 1) }) { result += it }
        val stitched = FloatArray(result.sumOf { it.size }).also { var p = 0; result.forEach { c -> c.copyInto(it, p); p += c.size } }
        assertEquals(input.size, stitched.size)
        for (i in input.indices) assertTrue("sample $i", abs(input[i] - stitched[i]) < 1e-5f)
    }

    @Test
    fun `crossfade requests chunks lazily and in order, holding at most two`() {
        val plan = ChunkPlan(25L * 32_000, 320_000, 32_000)
        val requested = ArrayList<Int>()
        val emittedBeforeRequest = ArrayList<Int>()
        var outCalls = 0
        crossfade(plan, { i ->
            requested += i
            emittedBeforeRequest += outCalls
            val r = plan.chunks[i]
            FloatArray((r.last - r.first + 1).toInt())
        }) { outCalls++ }
        assertEquals(listOf(0, 1, 2), requested)
        // Each chunk after the first is requested only once the previous chunk's body (and overlap mix) went out:
        // out() calls so far are 0, then body0 (1), then +mix0 +body1 (3). An eager fetch would record 0 for all.
        assertEquals(listOf(0, 1, 3), emittedBeforeRequest)
    }

    private fun feed(r: StreamingResampler, input: FloatArray, bufferSize: Int): FloatArray {
        val parts = ArrayList<FloatArray>()
        var start = 0
        while (start < input.size) {
            val end = minOf(start + bufferSize, input.size)
            parts += r.process(input.copyOfRange(start, end))
            start = end
        }
        val out = FloatArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) { p.copyInto(out, at); at += p.size }
        return out
    }

    private fun sine(rate: Int, seconds: Int) =
        FloatArray(rate * seconds) { sin(2.0 * PI * 440.0 * it / rate).toFloat() }

    @Test
    fun `streaming resampling over many buffers matches one-shot length`() {
        val input = sine(44_100, 60)
        val out = feed(StreamingResampler(44_100, 32_000), input, 1152)
        val expected = input.size.toLong() * 32_000 / 44_100
        assertTrue("length ${out.size} vs $expected", abs(out.size - expected) <= 1)
        var crossings = 0
        for (i in 1 until out.size) if ((out[i - 1] < 0f) != (out[i] < 0f)) crossings++
        assertTrue("zero crossings: $crossings", abs(crossings - 880 * 60) <= 2 * 60)
    }

    @Test
    fun `streaming resampling of 48 kHz decoder buffers keeps its length`() {
        val input = sine(48_000, 60)
        val out = feed(StreamingResampler(48_000, 32_000), input, 1024)
        val expected = input.size.toLong() * 32_000 / 48_000
        assertTrue("length ${out.size} vs $expected", abs(out.size - expected) <= 1)
    }

    @Test
    fun `streaming resampling is seamless across buffers`() {
        val input = FloatArray(20_000) { sin(it * 0.37).toFloat() * 0.8f }
        val whole = StreamingResampler(44_100, 32_000).process(input)
        val streamed = feed(StreamingResampler(44_100, 32_000), input, 1152)
        assertEquals(whole.size, streamed.size)
        for (i in whole.indices) assertEquals("sample $i", whole[i], streamed[i], 1e-4f)
        val upWhole = StreamingResampler(22_050, 32_000).process(input)
        val upStreamed = feed(StreamingResampler(22_050, 32_000), input, 333)
        assertEquals(upWhole.size, upStreamed.size)
        for (i in upWhole.indices) assertEquals("up sample $i", upWhole[i], upStreamed[i], 1e-4f)
    }

    @Test
    fun `streaming resampling at the same rate passes buffers through`() {
        val input = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertSame(input, StreamingResampler(32_000, 32_000).process(input))
    }

    private fun le(size: Int) = java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN)

    @Test
    fun `16-bit and float stereo average to mono`() {
        val pcm16 = le(8).putShort(16384).putShort(0).putShort(-32768).putShort(-32768).flip() as java.nio.ByteBuffer
        val mono16 = interleavedToMono(pcm16, 2, android.media.AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(listOf(0.25f, -1f), mono16.toList())
        val pcmF = le(8).putFloat(0.5f).putFloat(0.25f).flip() as java.nio.ByteBuffer
        assertEquals(listOf(0.375f), interleavedToMono(pcmF, 2, android.media.AudioFormat.ENCODING_PCM_FLOAT).toList())
    }

    @Test
    fun `24-bit packed PCM is sign-extended and scaled`() {
        // Two stereo frames: (+half, -half), (max, min) in little-endian 3-byte samples.
        val bytes = byteArrayOf(
            0x00, 0x00, 0x40, 0x00, 0x00, 0xC0.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0x7F, 0x00, 0x00, 0x80.toByte(),
        )
        val buf = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val mono = interleavedToMono(buf, 2, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED)
        assertEquals(2, mono.size)
        assertEquals(0f, mono[0], 1e-6f)
        assertEquals((8_388_607f / 8_388_608f - 1f) / 2f, mono[1], 1e-6f)
        val single = java.nio.ByteBuffer.wrap(byteArrayOf(0x00, 0x00, 0xC0.toByte())).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(-0.5f, interleavedToMono(single, 1, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED)[0], 1e-6f)
    }

    @Test
    fun `32-bit integer PCM is scaled to -1 to 1`() {
        val buf = le(12).putInt(Int.MIN_VALUE).putInt(1 shl 30).putInt(0).flip() as java.nio.ByteBuffer
        val mono = interleavedToMono(buf, 1, android.media.AudioFormat.ENCODING_PCM_32BIT)
        assertEquals(listOf(-1f, 0.5f, 0f), mono.toList())
    }

    @Test(expected = java.io.IOException::class)
    fun `an unknown encoding is refused`() {
        interleavedToMono(le(4), 1, 12345)
    }

    @Test
    fun `pcm16 round-trips and clamps`() {
        val bytes = Pcm16.encode(floatArrayOf(0.5f, -1f, 2f))
        assertEquals(listOf(0.5f, -1f, 32767f / 32768f), Pcm16.decode(bytes).toList())
    }
}
