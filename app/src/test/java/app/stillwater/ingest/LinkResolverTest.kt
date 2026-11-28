package app.stillwater.ingest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkResolverTest {
    @Test fun `prefers og video secure url and resolves relative paths`() {
        val html = """
            <html><head>
            <meta content="Sunset &amp; Waves" property="og:title">
            <meta property='og:video' content='/media/plain.mp4'>
            <meta property="og:video:secure_url" content="https://cdn.example.com/secure.mp4">
            <title>ignored</title>
            </head><body><video src="inline.webm"></video></body></html>
        """.trimIndent()
        val info = LinkResolver.parse("https://example.com/watch/1", html)
        assertEquals("Sunset & Waves", info.title)
        assertEquals(
            listOf("https://cdn.example.com/secure.mp4", "https://example.com/media/plain.mp4", "https://example.com/watch/inline.webm"),
            info.mediaUrls,
        )
    }

    @Test fun `falls back to source elements and title tag`() {
        val html = """<title> My   Clip </title><video><source src="a.m3u8" type="application/x-mpegURL"><source src="b.mp4" type="video/mp4"></video>"""
        val info = LinkResolver.parse("http://h/p/", html)
        assertEquals("My Clip", info.title)
        assertEquals(listOf("http://h/p/b.mp4"), info.mediaUrls)
    }

    @Test fun `ignores blob and data urls`() {
        val info = LinkResolver.parse("https://h/", """<video src="blob:https://h/abc"></video><video src="data:video/mp4;base64,AA"></video>""")
        assertTrue(info.mediaUrls.isEmpty())
    }

    @Test fun `hls and dash sources are streams, not files`() {
        val html = """
            <video><source src="/hls/master.m3u8" type="application/vnd.apple.mpegurl">
            <source src="https://cdn.example.com/d/manifest.mpd" type="application/dash+xml"></video>
            <meta property="og:video" content="https://cdn.example.com/live/index.m3u8?token=1">
        """.trimIndent()
        val info = LinkResolver.parse("https://example.com/watch", html)
        assertTrue(info.mediaUrls.isEmpty())
        assertEquals(
            listOf(
                "https://example.com/hls/master.m3u8",
                "https://cdn.example.com/d/manifest.mpd",
                "https://cdn.example.com/live/index.m3u8?token=1",
            ),
            info.streamUrls,
        )
    }

    @Test fun `finds media urls in player scripts, including json-escaped ones`() {
        val html = """
            <script>jwplayer("p").setup({ file: "https://cdn.example.com/v/clip-720.mp4?e=1&amp;s=2", image: "x.jpg" });</script>
            <script>var cfg = {"sources":[{"src":"https:\/\/media.example.net\/hls\/v.m3u8"}]};</script>
            <img src="https://cdn.example.com/poster.mp4.jpg">
        """.trimIndent()
        val info = LinkResolver.parse("https://example.com/", html)
        assertEquals(listOf("https://cdn.example.com/v/clip-720.mp4?e=1&s=2"), info.mediaUrls)
        assertEquals(listOf("https://media.example.net/hls/v.m3u8"), info.streamUrls)
    }

    @Test fun `iframe embeds are kept, ads and widgets are not`() {
        val html = """
            <iframe src="https://player.vimeo.com/video/123"></iframe>
            <iframe data-src="//www.dailymotion.com/embed/video/x8abc"></iframe>
            <iframe src="https://googleads.g.doubleclick.net/pagead/ads?x=1"></iframe>
            <iframe src="https://www.facebook.com/plugins/like.php?href=x"></iframe>
            <iframe src="about:blank"></iframe>
        """.trimIndent()
        val info = LinkResolver.parse("https://blog.example.org/post", html)
        assertEquals(
            listOf("https://player.vimeo.com/video/123", "https://www.dailymotion.com/embed/video/x8abc"),
            info.embedUrls,
        )
        assertEquals(info.embedUrls, info.all)
    }

    @Test fun `og image becomes the preview image`() {
        val info = LinkResolver.parse("https://h/p", """<meta property="og:image" content="/thumb.jpg">""")
        assertEquals("https://h/thumb.jpg", info.imageUrl)
    }

    @Test fun `manifest detection by url and type`() {
        assertTrue(LinkResolver.isManifest("https://h/a/master.m3u8?x=1"))
        assertTrue(LinkResolver.isManifest("https://h/manifest.MPD"))
        assertTrue(!LinkResolver.isManifest("https://h/a.mp4"))
        assertTrue(LinkResolver.isManifestType("application/x-mpegURL; charset=utf-8"))
        assertTrue(LinkResolver.isManifestType("audio/mpegurl"))
        assertTrue(!LinkResolver.isManifestType("video/mp4"))
    }
}
