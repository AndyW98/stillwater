package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MusicXmlArchiveTest {
    @Test fun `the first rootfile is the published score even with additional formats`() {
        val xml = """
            <container xmlns="urn:container">
              <rootfiles>
                <rootfile full-path="scores/Clarinet.musicxml" media-type="application/vnd.recordare.musicxml+xml"/>
                <rootfile full-path="parts.pdf" media-type="application/pdf"/>
              </rootfiles>
            </container>
        """.trimIndent()
        assertEquals("scores/Clarinet.musicxml", MusicXml.primaryRootfile(xml.encodeToByteArray()))
    }

    @Test fun `MXL opens the rootfile even when it appears before the container`() {
        val score = """<?xml version="1.0"?><score-partwise version="4.0"/>"""
        val archive = archive(
            "decoy.xml" to "<not-the-score/>",
            "scores/Clarinet.musicxml" to score,
            "META-INF/container.xml" to container("scores/Clarinet.musicxml"),
        )
        assertEquals(score, MusicXml.read(compressed = true) { archive.inputStream() })
    }

    @Test fun `missing members and invalid paths fail without opening other files`() {
        val missing = archive("META-INF/container.xml" to container("missing.musicxml"))
        assertThrows(IOException::class.java) { MusicXml.read(compressed = true) { missing.inputStream() } }
        assertThrows(IOException::class.java) { MusicXml.primaryRootfile(container("../outside.musicxml").encodeToByteArray()) }
        assertThrows(IOException::class.java) { MusicXml.primaryRootfile("<unrelated/>".encodeToByteArray()) }
    }

    @Test fun `uncompressed scores retain their complete notation text`() {
        val score = "<score-partwise><work><work-title>Étude</work-title></work></score-partwise>"
        assertEquals(score, MusicXml.read(compressed = false) { score.byteInputStream() })
    }

    private fun container(root: String) =
        """<container><rootfiles><rootfile full-path="$root"/></rootfiles></container>"""

    private fun archive(vararg files: Pair<String, String>): ByteArray =
        ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                for ((name, xml) in files) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.encodeToByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
}
