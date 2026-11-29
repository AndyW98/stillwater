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

    @Test fun `a file that is not an ink layer is rejected`() {
        val file = tmp.newFile("junk.ink").apply { writeBytes(ByteArray(16) { 7 }) }
        val failure = runCatching { AndroidInkStore().load(file) }.exceptionOrNull()
        assertEquals(IllegalArgumentException::class, failure?.let { it::class })
    }

    @Test fun `saving replaces the previous layer and leaves no temp file`() {
        val file = tmp.newFile("layer.ink")
        AndroidInkStore().save(file, emptyMap())
        AndroidInkStore().save(file, emptyMap())
        assertEquals(listOf("layer.ink"), tmp.root.list()!!.toList())
    }
}
