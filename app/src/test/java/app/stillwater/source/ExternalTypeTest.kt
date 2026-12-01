package app.stillwater.source

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalTypeTest {
    @Test fun `other apps get the recorded type, or the extension's when it says nothing`() {
        assertEquals("application/zip", externalType("application/zip", "musicxml"))
        assertEquals("application/vnd.recordare.musicxml+xml", externalType(null, "musicxml"))
        assertEquals("application/vnd.recordare.musicxml+xml", externalType("application/octet-stream", "musicxml"))
        assertEquals("application/vnd.recordare.musicxml", externalType(null, "mxl"))
        assertEquals(null, externalType(null, "xyz"))
    }
}
