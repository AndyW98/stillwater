package app.stillwater.ingest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedTextTest {
    @Test fun `extracts the first link from shared text`() {
        assertEquals("https://youtu.be/abc123", SharedText.firstUrl("https://youtu.be/abc123"))
        assertEquals("https://www.youtube.com/watch?v=x&t=10", SharedText.firstUrl("Watch this! https://www.youtube.com/watch?v=x&t=10"))
        assertEquals("https://vimeo.com/123", SharedText.firstUrl("Look (https://vimeo.com/123)."))
        assertEquals("http://a.example/x", SharedText.firstUrl("http://a.example/x then https://b.example/y"))
        assertEquals("https://h/p", SharedText.firstUrl("\"Title\"\nhttps://h/p\n"))
    }

    @Test fun `no link`() {
        assertNull(SharedText.firstUrl("just some words"))
        assertNull(SharedText.firstUrl(null))
        assertNull(SharedText.firstUrl("ftp://h/x"))
        assertNull(SharedText.firstUrl("https://"))
    }
}
