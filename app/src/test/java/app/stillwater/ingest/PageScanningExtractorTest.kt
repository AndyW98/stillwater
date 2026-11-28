package app.stillwater.ingest

import app.stillwater.extract.Downloaded
import app.stillwater.extract.LinkExtractor
import app.stillwater.extract.LinkInfo
import app.stillwater.extract.Quality
import app.stillwater.extract.UnsupportedLinkByExtractorException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PageScanningExtractorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val client = OkHttpClient()

    /** Fake yt-dlp: knows only the URLs in [known]; everything else is "Unsupported URL". */
    private class FakeYtDlp(val known: Map<String, LinkInfo> = emptyMap(), val inspectError: Exception? = null) : LinkExtractor {
        val downloads = mutableListOf<String>()
        override suspend fun inspect(url: String): LinkInfo =
            known[url] ?: throw (inspectError ?: UnsupportedLinkByExtractorException("No video found at that link."))
        override suspend fun download(
            url: String, quality: Quality, outDir: File, baseName: String, subtitleLangs: List<String>, onProgress: suspend (Float?) -> Unit,
        ): Downloaded {
            if (url !in known) throw UnsupportedLinkByExtractorException("No video found at that link.")
            downloads += url
            return Downloaded(File(outDir, "$baseName.mp4").apply { writeText("video") })
        }
        override suspend fun version() = "test"
        override suspend fun update() = false
    }

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun page(html: String) =
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html; charset=utf-8").body(html).build())

    private fun single(title: String?, url: String) = LinkInfo.Single(title, url, "Uploader", 30.0, null, "Vimeo", listOf(720))

    @Test fun `what yt-dlp recognises is returned unchanged, without fetching the page`() = runTest {
        val url = server.url("/watch").toString()
        val info = single("Known", url)
        assertSame(info, PageScanningExtractor(FakeYtDlp(mapOf(url to info)), client).inspect(url))
        assertEquals(0, server.requestCount)
    }

    @Test fun `a page with one direct file becomes a single video found on the page`() = runTest {
        page("""<title>Garden tour</title><meta property="og:image" content="/t.jpg"><video src="/media/tour.mp4"></video>""")
        val url = server.url("/blog/tour").toString()
        val info = PageScanningExtractor(FakeYtDlp(), client).inspect(url) as LinkInfo.Single
        assertEquals("Garden tour", info.title)
        assertEquals(url, info.webpageUrl)
        assertEquals(PageScanningExtractor.SITE, info.site)
        assertEquals(server.url("/t.jpg").toString(), info.thumbnailUrl)
    }

    @Test fun `a page with several videos becomes a list found on the page`() = runTest {
        page(
            """
            <title>Trip</title>
            <video src="/a.mp4"></video>
            <source src="/b/master.m3u8" type="application/x-mpegURL">
            <iframe src="https://player.vimeo.com/video/42"></iframe>
            """.trimIndent(),
        )
        val info = PageScanningExtractor(FakeYtDlp(), client).inspect(server.url("/trip").toString()) as LinkInfo.Playlist
        assertTrue(info.foundOnPage)
        assertEquals(
            listOf(server.url("/a.mp4").toString(), server.url("/b/master.m3u8").toString(), "https://player.vimeo.com/video/42"),
            info.entries.map { it.url },
        )
        assertEquals(listOf("Trip (1)", "Trip (2)", "Trip (3)"), info.entries.map { it.title })
    }

    @Test fun `a single embed is described by yt-dlp, keeping the page title if it has none`() = runTest {
        page("""<title>My post</title><iframe src="https://player.vimeo.com/video/7"></iframe>""")
        val embed = "https://player.vimeo.com/video/7"
        val ex = PageScanningExtractor(FakeYtDlp(mapOf(embed to single(null, embed))), client)
        val info = ex.inspect(server.url("/post").toString()) as LinkInfo.Single
        assertEquals("My post", info.title)
        assertEquals(listOf(720), info.heights) // from yt-dlp, so quality choices still work
    }

    @Test fun `yt-dlp's own error is kept when the page has no video either`() = runTest {
        page("<title>Nothing here</title><p>text</p>")
        val err = IOException("Unable to extract video data")
        val e = runCatching {
            PageScanningExtractor(FakeYtDlp(inspectError = err), client).inspect(server.url("/x").toString())
        }.exceptionOrNull()
        assertSame(err, e)
    }

    @Test fun `downloading a page yt-dlp rejects uses its stream through yt-dlp`() = runTest {
        page("""<source src="/hls/index.m3u8" type="application/vnd.apple.mpegurl">""")
        val stream = server.url("/hls/index.m3u8").toString()
        val yt = FakeYtDlp(mapOf(stream to single("S", stream)))
        val out = PageScanningExtractor(yt, client).download(server.url("/live").toString(), Quality.BEST, tmp.root, "v1") {}
        assertEquals(listOf(stream), yt.downloads)
        assertTrue(out.video.exists())
    }

    @Test fun `downloading a page with only direct files is left to plain http`() = runTest {
        page("""<video src="/a.mp4"></video>""")
        val e = runCatching {
            PageScanningExtractor(FakeYtDlp(), client).download(server.url("/p").toString(), Quality.BEST, tmp.root, "v2") {}
        }.exceptionOrNull()
        assertTrue(e is UnsupportedLinkByExtractorException) // SmartLinkAcquirer then uses HttpLinkAcquirer
    }
}
