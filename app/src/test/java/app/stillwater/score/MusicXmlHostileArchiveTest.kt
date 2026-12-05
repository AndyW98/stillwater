package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Importing an untrusted .mxl must fail cleanly, never read other files or exhaust memory (#53, #90). */
class MusicXmlHostileArchiveTest {
    private fun container(root: String) =
        """<container><rootfiles><rootfile full-path="$root"/></rootfiles></container>"""

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { z ->
            for ((name, bytes) in files) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
    }.toByteArray()

    @Test fun `a container that declares an external entity is rejected and never resolved`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE c [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <container><rootfiles><rootfile full-path="&x;"/></rootfiles></container>"""
        val archive = zip("META-INF/container.xml" to xxe.encodeToByteArray())
        val e = assertThrows(Exception::class.java) { MusicXml.read(compressed = true) { archive.inputStream() } }
        assertTrue(e.message.orEmpty(), !e.message.orEmpty().contains("root:"))
    }

    @Test fun `rootfile paths that leave the archive are all refused`() {
        listOf("/etc/passwd", "a//b.xml", "./score.xml", "a/../../b.xml", "..\\b.xml", "file:/etc/passwd", " ")
            .forEach { bad ->
                assertThrows("path <$bad>", Exception::class.java) { MusicXml.primaryRootfile(container(bad).encodeToByteArray()) }
            }
    }

    @Test fun `a score that inflates past the limit is refused instead of loaded`() {
        // 17 MiB of one repeated byte compresses to a few KiB, so only the inflate limit can stop it.
        val bomb = zip(
            "META-INF/container.xml" to container("big.musicxml").encodeToByteArray(),
            "big.musicxml" to ByteArray(17 * 1024 * 1024) { 'a'.code.toByte() },
        )
        assertTrue("fixture should be small on disk", bomb.size < 200_000)
        val e = assertThrows(IOException::class.java) { MusicXml.read(compressed = true) { bomb.inputStream() } }
        assertTrue(e.message.orEmpty().contains("too large"))
    }

    @Test fun `a score just under the limit still opens`() {
        val body = "<score-partwise>" + "x".repeat(1_000_000) + "</score-partwise>"
        val ok = zip(
            "META-INF/container.xml" to container("s.musicxml").encodeToByteArray(),
            "s.musicxml" to body.encodeToByteArray(),
        )
        assertEquals(body, MusicXml.read(compressed = true) { ok.inputStream() })
    }
}
