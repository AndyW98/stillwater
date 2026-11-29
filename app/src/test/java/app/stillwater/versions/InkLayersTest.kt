package app.stillwater.versions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Only the framing is testable here: Ink's native library doesn't load on the JVM, so a save/load round
 * trip of real strokes needs a device.
 */
class InkLayersTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `an empty layer and a missing file load as no strokes`() {
        val file = tmp.newFile("empty.ink")
        AndroidInkStore().save(file, mapOf(3 to emptyList()))
        assertTrue(AndroidInkStore().load(file).isEmpty())
        assertTrue(AndroidInkStore().load(tmp.root.resolve("missing.ink")).isEmpty())
    }

    private fun layer(name: String, build: java.io.DataOutputStream.() -> Unit): java.io.File =
        tmp.newFile(name).also { f -> java.io.DataOutputStream(f.outputStream()).use(build) }

    private val magic = 0x53574E4B

    private fun assertCorrupt(file: java.io.File) {
        val e = runCatching { AndroidInkStore().load(file) }.exceptionOrNull()
        assertTrue("expected IOException but was $e", e is java.io.IOException)
        assertTrue(e!!.message!!.contains("Corrupt ink layer"))
    }

    @Test fun `a file that is not an ink layer is rejected`() = assertCorrupt(tmp.newFile("junk.ink").apply { writeBytes(ByteArray(16) { 7 }) })

    @Test fun `an empty file is rejected`() = assertCorrupt(tmp.newFile("zero.ink"))

    @Test fun `a truncated body is rejected`() = assertCorrupt(layer("trunc.ink") { writeInt(magic); writeInt(1); writeInt(1); writeInt(0) })

    @Test fun `counts larger than the file could hold are rejected`() {
        assertCorrupt(layer("pages.ink") { writeInt(magic); writeInt(1); writeInt(Int.MAX_VALUE) })
        assertCorrupt(layer("neg.ink") { writeInt(magic); writeInt(1); writeInt(-1) })
        assertCorrupt(layer("strokes.ink") { writeInt(magic); writeInt(1); writeInt(1); writeInt(0); writeInt(1_000_000) })
    }

    @Test fun `a negative or oversized blob length is rejected before decoding`() {
        fun stroke(len: Int) = layer("blob$len.ink") {
            writeInt(magic); writeInt(1); writeInt(1); writeInt(0); writeInt(1)
            writeInt(0); writeFloat(1f); writeFloat(1f); writeInt(len)
        }
        assertCorrupt(stroke(-5))
        assertCorrupt(stroke(Int.MAX_VALUE))
    }

    @Test fun `a newer format version is rejected with a clear message`() {
        val f = layer("future.ink") { writeInt(magic); writeInt(99); writeInt(0) }
        val e = runCatching { AndroidInkStore().load(f) }.exceptionOrNull()
        assertTrue(e is java.io.IOException)
        assertTrue(e!!.message!!.contains("newer"))
    }

    @Test fun `an empty layer is written with the current version`() {
        val file = tmp.newFile("v.ink")
        AndroidInkStore().save(file, emptyMap())
        java.io.DataInputStream(file.inputStream()).use {
            assertEquals(magic, it.readInt())
            assertEquals(1, it.readInt())
        }
    }

    @Test fun `saving replaces a previous file and leaves no temp file`() {
        val file = tmp.newFile("layer.ink").apply { writeBytes(ByteArray(100) { 1 }) }
        AndroidInkStore().save(file, emptyMap())
        assertEquals(12L, file.length()) // magic + version + zero pages
        assertEquals(listOf("layer.ink"), tmp.root.list()!!.toList())
    }
}
