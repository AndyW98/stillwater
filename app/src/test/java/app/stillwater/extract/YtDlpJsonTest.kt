package app.stillwater.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpJsonTest {
    private fun fixture(name: String) = javaClass.getResource("/ytdlp/$name")!!.readText()

    @Test fun `real generic page - title from og tags and relative thumbnail resolved`() {
        val info = YtDlpJson.parse(fixture("generic-single.json"), "http://127.0.0.1:8766/single.html") as LinkInfo.Single
        assertEquals("Harbor at dawn", info.title)
        assertEquals("http://127.0.0.1:8766/thumb.jpg", info.thumbnailUrl)
        assertEquals("Generic", info.site)
        assertTrue(info.heights.isEmpty())
    }

    @Test fun `real generic page with several videos - flat playlist entries`() {
        val info = YtDlpJson.parse(fixture("generic-playlist.json"), "http://127.0.0.1:8766/multi.html") as LinkInfo.Playlist
        assertEquals("Two clips", info.title)
        assertEquals(
            listOf("http://127.0.0.1:8766/clip.mp4", "http://127.0.0.1:8766/clip2.mp4"),
            info.entries.map { it.url },
        )
        assertEquals("Two clips (1)", info.entries[0].title)
    }

    @Test fun `real direct file`() {
        val info = YtDlpJson.parse(fixture("direct-file.json"), "http://127.0.0.1:8766/clip.mp4") as LinkInfo.Single
        assertEquals("clip", info.title)
        assertNull(info.thumbnailUrl)
    }

    @Test fun `site video - metadata and distinct heights highest first`() {
        val info = YtDlpJson.parse(fixture("site-video.json"), "https://youtu.be/abc123") as LinkInfo.Single
        assertEquals("How tides work", info.title)
        assertEquals("Ocean Channel", info.uploader)
        assertEquals(212.0, info.durationSec!!, 0.0)
        assertEquals("https://www.youtube.com/watch?v=abc123", info.webpageUrl)
        assertEquals(listOf(2160, 1080, 720, 360), info.heights)
    }

    @Test fun `site playlist - entries without a usable url are skipped`() {
        val info = YtDlpJson.parse(fixture("site-playlist.json"), "https://www.youtube.com/playlist?list=PL1") as LinkInfo.Playlist
        assertEquals(listOf("Waves", "Currents"), info.entries.map { it.title })
        assertEquals("Ocean Channel", info.uploader)
    }

    @Test fun `warnings before the json are ignored, garbage fails clearly`() {
        val withWarning = "WARNING: something\n" + fixture("direct-file.json")
        assertEquals("clip", YtDlpJson.parse(withWarning, "u").title)
        assertTrue(runCatching { YtDlpJson.parse("ERROR: nope", "u") }.isFailure)
    }
}
