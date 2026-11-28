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
}
