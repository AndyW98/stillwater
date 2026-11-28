package app.stillwater.ingest

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.StorageMode
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpLinkAcquirerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var acquirer: HttpLinkAcquirer
    private lateinit var storage: LibraryStorage
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }

    @Before fun setUp() {
        server.start()
        storage = LibraryStorage(tmp.root)
        acquirer = HttpLinkAcquirer(OkHttpClient(), storage)
    }

    @After fun tearDown() = server.close()

    private fun video() = MockResponse.Builder()
        .addHeader("Content-Type", "video/mp4")
        .body(Buffer().write(bytes))
        .build()

    @Test fun `downloads a direct video link into the folder`() = runTest {
        server.enqueue(video())
        val progress = mutableListOf<Float?>()
        val a = acquirer.acquire(AcquireJob("v1", server.url("/x/clip.mp4").toString(), StorageMode.MANAGED, 3)) { progress += it }
        val rel = (a.location as MediaLocation.Managed).relativePath
        assertEquals("library/f3/v1.mp4", rel)
        assertArrayEquals(bytes, storage.resolve(rel).readBytes())
        assertEquals(bytes.size.toLong(), a.sizeBytes)
        assertEquals(1f, progress.last())
        assertTrue(!storage.tempFile("v1").exists())
    }

    @Test fun `follows og video from an html page`() = runTest {
        val page = """<meta property="og:title" content="Page Clip"><meta property="og:video" content="/media/real.webm">"""
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html; charset=utf-8").body(page).build())
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "video/webm").body(Buffer().write(bytes)).build())
        val a = acquirer.acquire(AcquireJob("v2", server.url("/watch?v=1").toString(), StorageMode.MANAGED, null)) {}
        assertEquals("Page Clip", a.titleHint)
        assertEquals("library/unsorted/v2.webm", (a.location as MediaLocation.Managed).relativePath)
        server.takeRequest()
        assertEquals("/media/real.webm", server.takeRequest().url.encodedPath)
    }

    @Test fun `html page without a video fails with a clear message`() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<title>nothing</title>").build())
        val e = runCatching {
            acquirer.acquire(AcquireJob("v3", server.url("/").toString(), StorageMode.MANAGED, null)) {}
        }.exceptionOrNull()
        assertTrue(e is UnsupportedLinkException)
        assertTrue(e!!.message!!.contains("No downloadable video"))
    }

    @Test fun `a streaming playlist is never saved as if it were the video`() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/vnd.apple.mpegurl").body("#EXTM3U\n").build())
        val e = runCatching {
            acquirer.acquire(AcquireJob("v7", server.url("/live/master.m3u8").toString(), StorageMode.MANAGED, null)) {}
        }.exceptionOrNull()
        assertTrue(e is UnsupportedLinkException)
        assertTrue(e!!.message!!.contains("streaming playlist"))
    }

    @Test fun `a page with only a streamed video says so`() = runTest {
        server.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "text/html")
                .body("""<source src="/s.m3u8" type="application/x-mpegURL">""").build(),
        )
        val e = runCatching {
            acquirer.acquire(AcquireJob("v8", server.url("/p").toString(), StorageMode.MANAGED, null)) {}
        }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("streamed or embedded"))
    }

    @Test fun `downloads a direct PDF link as a pdf file`() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/pdf").body(Buffer().write(bytes)).build())
        val a = acquirer.acquire(AcquireJob("p1", server.url("/download?id=9").toString(), StorageMode.MANAGED, null)) {}
        val rel = (a.location as MediaLocation.Managed).relativePath
        assertEquals("library/unsorted/p1.pdf", rel)
        assertEquals("application/pdf", a.mimeType)
        assertArrayEquals(bytes, storage.resolve(rel).readBytes())
    }

    private fun octetStream() = MockResponse.Builder()
        .addHeader("Content-Type", "application/octet-stream").body(Buffer().write(bytes)).build()

    @Test fun `a peer's video with a generic type is still saved as a video`() = runTest {
        server.enqueue(octetStream())
        val job = AcquireJob("g1", server.url("/api/v1/videos/v1/stream").toString(), StorageMode.MANAGED, null, expectedKind = FileKind.VIDEO)
        val a = acquirer.acquire(job) {}
        assertEquals("library/unsorted/g1.mp4", (a.location as MediaLocation.Managed).relativePath)
        assertEquals("video/mp4", a.mimeType)
    }

    @Test fun `a generic type on an extensionless link with no other hint stays a plain file`() = runTest {
        server.enqueue(octetStream())
        val a = acquirer.acquire(AcquireJob("g2", server.url("/download").toString(), StorageMode.MANAGED, null)) {}
        assertEquals("library/unsorted/g2.bin", (a.location as MediaLocation.Managed).relativePath)
        assertNull(a.mimeType)
    }

    @Test fun `a server type that contradicts a known extension is not stored`() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/plain").body(Buffer().write(bytes)).build())
        val a = acquirer.acquire(AcquireJob("g3", server.url("/clips/a.mp4").toString(), StorageMode.MANAGED, null)) {}
        assertEquals("library/unsorted/g3.mp4", (a.location as MediaLocation.Managed).relativePath)
        assertEquals("video/mp4", a.mimeType)
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/mp4").body(Buffer().write(bytes)).build())
        val b = acquirer.acquire(AcquireJob("g4", server.url("/stream").toString(), StorageMode.MANAGED, null)) {}
        assertEquals("library/unsorted/g4.mp4", (b.location as MediaLocation.Managed).relativePath)
        assertEquals("application/mp4", b.mimeType)
    }

    @Test fun `an html page is never saved as a file`() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<title>Notes</title><p>hi</p>").build())
        val e = runCatching {
            acquirer.acquire(AcquireJob("p2", server.url("/notes.pdf").toString(), StorageMode.MANAGED, null)) {}
        }.exceptionOrNull()
        assertTrue(e is UnsupportedLinkException)
        assertTrue(tmp.root.walk().none { it.isFile && it.name.startsWith("p2") })
    }

    @Test fun `http errors surface the status code`() = runTest {
        server.enqueue(MockResponse.Builder().code(404).build())
        val e = runCatching {
            acquirer.acquire(AcquireJob("v4", server.url("/gone.mp4").toString(), StorageMode.MANAGED, null)) {}
        }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("404"))
    }
}
