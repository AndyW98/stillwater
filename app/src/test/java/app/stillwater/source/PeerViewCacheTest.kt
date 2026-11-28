package app.stillwater.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class PeerViewCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val bytes = ByteArray(300_000) { (it * 13 % 256).toByte() }
    private lateinit var dir: File
    private lateinit var cache: PeerViewCache

    @Before fun setUp() {
        server.start()
        dir = File(tmp.root, "peer-view")
        cache = PeerViewCache(dir, OkHttpClient())
    }

    @After fun tearDown() = server.close()

    private fun pdf() = MockResponse.Builder().addHeader("Content-Type", "application/pdf").body(Buffer().write(bytes))

    @Test fun `a fetch leaves exactly the finished copy and reports progress`() = runBlocking {
        server.enqueue(pdf().build())
        val progress = mutableListOf<Float?>()
        val f = cache.fetch(server.url("/api/v1/files/p1/stream").toString(), "p1") { progress += it }
        assertEquals(File(dir, "p1.pdf"), f)
        assertArrayEquals(bytes, f.readBytes())
        assertEquals(listOf("p1.pdf"), dir.list()!!.toList())
        assertEquals(1f, progress.last())
    }

    @Test fun `a connection cut mid-body fails and leaves nothing behind`() = runBlocking {
        server.enqueue(pdf().onResponseBody(SocketEffect.CloseSocket()).build())
        try {
            cache.fetch(server.url("/x").toString(), "p1") {}
            fail("expected a failure")
        } catch (_: IOException) {
        }
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    @Test fun `an error response fails and leaves nothing behind`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())
        try {
            cache.fetch(server.url("/x").toString(), "p1") {}
            fail("expected a failure")
        } catch (_: IOException) {
        }
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    @Test fun `cancelling a fetch deletes the partial copy`() = runBlocking {
        server.enqueue(pdf().throttleBody(10_000, 200, TimeUnit.MILLISECONDS).build())
        val job = async(Dispatchers.Default) { cache.fetch(server.url("/x").toString(), "p1") {} }
        withTimeout(5_000) { while (!File(dir, "p1.part").exists()) delay(10) }
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue(job.isCancelled)
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    @Test fun `release deletes a copy and sweep empties the directory`() = runBlocking {
        server.enqueue(pdf().build())
        server.enqueue(pdf().build())
        cache.fetch(server.url("/a").toString(), "a") {}
        cache.fetch(server.url("/b").toString(), "b") {}
        File(dir, "left-over.part").writeText("x")
        cache.release("a")
        assertEquals(setOf("b.pdf", "left-over.part"), dir.list()!!.toSet())
        // A copy a reader still holds survives; everything else goes.
        cache.sweep()
        assertEquals(listOf("b.pdf"), dir.list()!!.toList())
        cache.release("b")
        File(dir, "older.pdf").writeText("x")
        cache.sweep()
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    @Test fun `at start-up sweep deletes every leftover`() {
        dir.mkdirs()
        File(dir, "a.pdf").writeText("x")
        File(dir, "b.part").writeText("x")
        PeerViewCache(dir, OkHttpClient()).sweep()
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }
}
