package app.stillwater.source

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalTypeTest {
    @Test fun `other apps get the recorded type, or the extension's when it says nothing`() {
        assertEquals("application/zip", externalType("application/zip", "zip"))
        // MusicXML recorded as plain XML (Android's guess) is still MusicXML, so XML/catch-all apps don't get it.
        assertEquals("application/vnd.recordare.musicxml+xml", externalType("text/xml", "musicxml"))
        assertEquals("application/vnd.recordare.musicxml+xml", externalType("application/xml", "MUSICXML"))
        assertEquals("application/vnd.recordare.musicxml+xml", externalType(null, "musicxml"))
        assertEquals("application/vnd.recordare.musicxml+xml", externalType("application/octet-stream", "musicxml"))
        assertEquals("application/vnd.recordare.musicxml", externalType(null, "mxl"))
        assertEquals(null, externalType(null, "xyz"))
    }
}
