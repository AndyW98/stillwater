package app.stillwater.ai.models

import app.stillwater.ai.models.ModelSetup.Companion.contentRangeStart
import app.stillwater.ai.models.ModelSetup.Companion.hasRoom
import app.stillwater.ai.models.ModelSetup.Companion.rangeHeader
import app.stillwater.ai.models.ModelSetup.Companion.requiredFreeBytes
import app.stillwater.ai.models.ModelSetup.Companion.resumeAction
import app.stillwater.ai.models.ModelSetup.Companion.resumeOffset
import app.stillwater.ai.models.ModelSetup.Companion.sha256
import app.stillwater.ai.models.ModelSetup.ResumeAction
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ModelSetupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun `resume offset continues a partial file and restarts an oversized one`() {
        assertEquals(0L, resumeOffset(0L, 100L))
        assertEquals(40L, resumeOffset(40L, 100L))
        assertEquals(100L, resumeOffset(100L, 100L))
        assertEquals(0L, resumeOffset(120L, 100L))
        assertEquals(120L, resumeOffset(120L, null))
        assertNull(rangeHeader(0L))
        assertEquals("bytes=40-", rangeHeader(40L))
    }

    @Test fun `responses decide whether to append, restart or stop`() {
        assertEquals(40L, contentRangeStart("bytes 40-99/100"))
        assertNull(contentRangeStart(null))
        assertEquals(ResumeAction.APPEND, resumeAction(206, 40L, 100L, 40L))
        assertEquals(ResumeAction.RESTART_WITHOUT_RANGE, resumeAction(206, 40L, 100L, 0L))
        assertEquals(ResumeAction.RESTART, resumeAction(200, 40L, 100L, null))
        assertEquals(ResumeAction.RESTART, resumeAction(200, 0L, 100L, null))
        assertEquals(ResumeAction.COMPLETE, resumeAction(416, 100L, 100L, null))
        assertEquals(ResumeAction.RESTART_WITHOUT_RANGE, resumeAction(416, 40L, 100L, null))
        assertEquals(ResumeAction.FAIL, resumeAction(404, 0L, 100L, null))
    }

    @Test fun `free space covers the rest of the download plus the converted model`() {
        val spec = ModelRegistry.isolatePart
        val needed = requiredFreeBytes(spec, 0L)
        assertEquals(1_368_919_887L + 4_184L + 733_000_000L + ModelSetup.FREE_SPACE_MARGIN, needed)
        assertEquals(needed - 1_000_000L, requiredFreeBytes(spec, 1_000_000L))
        assertTrue(hasRoom(needed, needed))
        assertFalse(hasRoom(needed - 1, needed))
    }

    @Test fun `sha256 of a file`() {
        val f = tmp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256(f))
    }

    @Test fun `download resumes a partial file with a range request`() = runBlocking {
        val data = ByteArray(1000) { it.toByte() }
        val part = tmp.newFile("m.part").apply { writeBytes(data.copyOf(400)) }
        server.enqueue(
            MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 400-999/1000")
                .body(okio.Buffer().write(data, 400, 600)).build(),
        )
        var last = 0L
        ModelSetup(OkHttpClient()).download(server.url("/m").toString(), part, 1000L) { last = it }
        assertEquals("bytes=400-", server.takeRequest().headers["Range"])
        assertTrue(data.contentEquals(part.readBytes()))
        assertEquals(1000L, last)
    }

    @Test fun `a server that ignores the range restarts the file`() = runBlocking {
        val data = ByteArray(500) { (it * 3).toByte() }
        val part = tmp.newFile("m.part").apply { writeBytes(ByteArray(200)) }
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(data)).build())
        ModelSetup(OkHttpClient()).download(server.url("/m").toString(), part, 500L) {}
        assertTrue(data.contentEquals(part.readBytes()))
    }

    private fun spec(ckpt: ByteArray, ckptSha: String?) = ModelSpec(
        id = "t", name = "T",
        downloads = listOf(
            ModelDownload(server.url("/ckpt").toString(), "t.ckpt", ckpt.size.toLong(), ckptSha),
            ModelDownload(server.url("/yaml").toString(), "t.yaml", null, null),
        ),
        preparation = ModelPreparation.BS_ROFORMER_CHECKPOINT,
        installedFileName = "t.gguf",
        installedBytes = 10L,
        format = ModelFormat.GGUF,
        licence = ModelLicence("MIT", "https://example.org/licence"),
        sourceUrl = "https://example.org",
    )

    @Test fun `set-up downloads, verifies, converts and deletes the downloads`() = runBlocking {
        val ckpt = "checkpoint".toByteArray()
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(ckpt)).build())
        server.enqueue(MockResponse.Builder().body("config: 1").build())
        val dir = File(tmp.root, "setup")
        val out = File(tmp.root, "t.gguf")
        val states = mutableListOf<ModelState>()
        val setup = ModelSetup(OkHttpClient(), freeBytes = { Long.MAX_VALUE }, preparers = mapOf(ModelPreparation.BS_ROFORMER_CHECKPOINT to ModelPreparer { (c, y), o, progress, _ ->
            assertEquals("checkpoint", c.readText())
            assertEquals("config: 1", y.readText())
            progress(0.5f)
            o.writeText("GGUF")
        }))
        setup.run(spec(ckpt, sha(ckpt)), dir, out) { states += it }
        assertEquals("GGUF", out.readText())
        assertFalse(dir.exists())
        assertTrue(states.first() is ModelState.Downloading)
        assertTrue(ModelState.Preparing(0.5f) in states)
    }

    @Test fun `a damaged download fails and is deleted`() = runBlocking {
        val ckpt = "checkpoint".toByteArray()
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(ckpt)).build())
        val dir = File(tmp.root, "setup")
        val setup = ModelSetup(OkHttpClient(), freeBytes = { Long.MAX_VALUE }, preparers = mapOf(ModelPreparation.BS_ROFORMER_CHECKPOINT to ModelPreparer { _, _, _, _ -> fail() }))
        try {
            setup.run(spec(ckpt, "00".repeat(32)), dir, File(tmp.root, "t.gguf")) {}
            fail("expected a failure")
        } catch (e: ModelSetupException) {
            assertTrue(e.message!!.contains("damaged"))
        }
        assertFalse(File(dir, "t.ckpt.part").exists())
    }

    @Test fun `a download that ends early keeps its part file so the retry resumes`() = runBlocking {
        val ckpt = "checkpoint".toByteArray()
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(ckpt, 0, 4)).build())
        val dir = File(tmp.root, "setup")
        val setup = ModelSetup(OkHttpClient(), freeBytes = { Long.MAX_VALUE }, preparers = mapOf(ModelPreparation.BS_ROFORMER_CHECKPOINT to ModelPreparer { _, _, _, _ -> fail() }))
        try {
            setup.run(spec(ckpt, sha(ckpt)), dir, File(tmp.root, "t.gguf")) {}
            fail("expected a failure")
        } catch (e: java.io.IOException) {
            assertFalse(e is ModelSetupException) // retried, not shown as final
            assertTrue(e.message!!.contains("stopped early"))
        }
        assertEquals("chec", File(dir, "t.ckpt.part").readText())
    }

    @Test fun `set-up stops before downloading when space is short`() = runBlocking {
        val setup = ModelSetup(OkHttpClient(), freeBytes = { 5L }, preparers = mapOf(ModelPreparation.BS_ROFORMER_CHECKPOINT to ModelPreparer { _, _, _, _ -> fail() }))
        try {
            setup.run(spec(ByteArray(10), null), File(tmp.root, "setup"), File(tmp.root, "t.gguf")) {}
            fail("expected a failure")
        } catch (e: ModelSetupException) {
            assertTrue(e.message!!.startsWith("Not enough space"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun `a single download of unknown size is installed as the model`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("lmgg-weights").build())
        val spec = ModelRegistry.whisperBase.copy(
            downloads = listOf(ModelDownload(server.url("/ggml-base.bin").toString(), "ggml-base.bin", null, null)),
        )
        val dir = File(tmp.root, "setup")
        val out = File(tmp.root, "models/ggml-base.bin")
        ModelSetup(OkHttpClient(), freeBytes = { Long.MAX_VALUE }).run(spec, dir, out) {}
        assertEquals("lmgg-weights", out.readText())
        assertFalse(dir.exists())
    }

    @Test fun `a preparation the app has no step for fails clearly`() = runBlocking {
        val ckpt = "checkpoint".toByteArray()
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(ckpt)).build())
        server.enqueue(MockResponse.Builder().body("config: 1").build())
        try {
            ModelSetup(OkHttpClient(), freeBytes = { Long.MAX_VALUE }).run(spec(ckpt, null), File(tmp.root, "setup"), File(tmp.root, "t.gguf")) {}
            fail("expected a failure")
        } catch (e: ModelSetupException) {
            assertTrue(e.message!!.contains("can't prepare"))
        }
    }
}
