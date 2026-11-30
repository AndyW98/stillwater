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
}
