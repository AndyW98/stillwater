package app.stillwater.isolation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PartIsolatorTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeCodec(private val samples: Int) : AudioCodec {
        var decodes = 0
        var encodes = 0
        override suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long {
            decodes++
            val buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until samples) buf.putShort(((i % 20000) - 10000).toShort())
            out.writeBytes(buf.array())
            return samples.toLong()
        }

        override suspend fun encodeAac(pcm: File, sampleRate: Int, out: File) {
            encodes++
            out.writeBytes(pcm.readBytes())
        }
    }

    private class CountingSeparator(private val failAfter: Int = Int.MAX_VALUE) : PartSeparator {
        override val sampleRate = 32_000
        override val chunkSeconds = 10
        override val overlapSeconds = 1
        override val isPlaceholder = false
        var calls = 0
        val queries = ArrayList<PartQuery>()
        override suspend fun prepare(query: PartQuery) { queries += query }
        override suspend fun separate(chunk: FloatArray): FloatArray {
            if (calls >= failAfter) throw IllegalStateException("boom")
            calls++
            return chunk
        }
    }

    private val query = PartQuery.Instrument("bass")
    private val samples = 25 * 32_000

    private fun shorts(f: File): ShortArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(b.remaining() / 2) { b.short }
    }

    private fun run(codec: FakeCodec, sep: PartSeparator, dir: File, progress: (Float) -> Unit = {}): File =
        runBlocking { PartIsolator(codec, sep, dir).run("file:///x.wav", query, progress) }

    @Test fun `a job decodes once, separates every chunk and encodes`() {
        val dir = tmp.newFolder("w")
        val codec = FakeCodec(samples)
        val sep = CountingSeparator()
        val out = run(codec, sep, dir)
        assertEquals(3, sep.calls)
        assertEquals(1, codec.decodes)
        assertEquals(1, codec.encodes)
        assertTrue(out.name.endsWith(".m4a"))
        val a = shorts(File(dir, "input.pcm"))
        val b = shorts(File(dir, "part.pcm"))
        assertEquals(a.size, b.size)
        for (i in a.indices) assertTrue("sample $i", kotlin.math.abs(a[i] - b[i]) <= 1)
    }

    @Test fun `progress rises to 1`() {
        val seen = ArrayList<Float>()
        run(FakeCodec(samples), CountingSeparator(), tmp.newFolder("w"), seen::add)
        assertTrue(seen.isNotEmpty())
        assertEquals(1f, seen.last(), 0f)
        for (i in 1 until seen.size) assertTrue(seen[i] >= seen[i - 1])
    }

    @Test fun `a rerun after a failure reuses finished chunks`() {
        val ref = tmp.newFolder("ref")
        run(FakeCodec(samples), CountingSeparator(), ref)
        val dir = tmp.newFolder("w")
        val codec = FakeCodec(samples)
        try {
            run(codec, CountingSeparator(failAfter = 2), dir)
            fail("expected failure")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertTrue(File(dir, "input.done").exists())
        val second = CountingSeparator()
        run(codec, second, dir)
        assertEquals(1, second.calls)
        assertEquals(1, codec.decodes)
        assertTrue(shorts(File(ref, "part.pcm")).contentEquals(shorts(File(dir, "part.pcm"))))
    }

    @Test fun `prepare is called once per run with the query`() {
        val sep = CountingSeparator()
        run(FakeCodec(samples), sep, tmp.newFolder("w"))
        assertEquals(listOf<PartQuery>(query), sep.queries)
    }

    @Test fun `a separator returning the wrong length fails the job`() {
        val bad = object : PartSeparator {
            override val sampleRate = 32_000
            override val chunkSeconds = 10
            override val overlapSeconds = 1
            override val isPlaceholder = false
            override suspend fun prepare(query: PartQuery) {}
            override suspend fun separate(chunk: FloatArray) = FloatArray(chunk.size - 1)
        }
        val dir = tmp.newFolder("w")
        try {
            run(FakeCodec(samples), bad, dir)
            fail("expected failure")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertTrue(dir.listFiles()!!.none { it.name.startsWith("chunk-") })
    }
}
