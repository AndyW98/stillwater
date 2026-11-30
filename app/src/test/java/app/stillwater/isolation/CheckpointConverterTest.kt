package app.stillwater.isolation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** The Kotlin half (temp file, rename, progress, cancellation); the native converter is checked on the host. */
class CheckpointConverterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ckpt by lazy { tmp.newFile("model.ckpt").apply { writeText("ckpt") } }
    private val configText = javaClass.getResource("/isolation/bs-roformer-config.yaml")!!.readText()
    private val config by lazy { tmp.newFile("config.yaml").apply { writeText(configText) } }
    private val out by lazy { File(tmp.root, "model.gguf") }

    /** Writes "gguf" over [tensors] steps, reporting each; stops when the callback says so. */
    private class FakeEngine(private val tensors: Int = 4, private val fail: Exception? = null) : CheckpointConverter.Engine {
        var seenConfig: BsRoformerConfig? = null
        var wroteTo: File? = null
        override fun convert(ckpt: File, out: File, config: BsRoformerConfig, onTensor: (Int, Int) -> Boolean): Boolean {
            seenConfig = config
            wroteTo = out
            out.writeText("partial")
            if (!onTensor(0, tensors)) return false
            for (i in 1..tensors) {
                fail?.takeIf { i == 2 }?.let { throw it }
                if (!onTensor(i, tensors)) return false
            }
            out.writeText("gguf")
            return true
        }
    }

    @Test fun `writes a temp file next to the output, then renames it`() {
        val engine = FakeEngine()
        val progress = mutableListOf<Float>()
        CheckpointConverter.convert(ckpt, config, out, { progress += it }, { false }, engine)
        assertEquals(File(out.path + ".tmp"), engine.wroteTo)
        assertEquals("gguf", out.readText())
        assertFalse(File(out.path + ".tmp").exists())
        assertEquals(listOf(0f, 0.25f, 0.5f, 0.75f, 1f), progress)
        assertEquals(53, engine.seenConfig!!.numStems)
    }

    @Test fun `replaces an existing output and a stale temp file`() {
        out.writeText("old")
        File(out.path + ".tmp").writeText("stale")
        CheckpointConverter.convert(ckpt, config, out, {}, { false }, FakeEngine())
        assertEquals("gguf", out.readText())
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test fun `cancelling between tensors throws and leaves nothing behind`() {
        var calls = 0
        assertThrows(CancellationException::class.java) {
            CheckpointConverter.convert(ckpt, config, out, { calls++ }, { calls >= 2 }, FakeEngine())
        }
        assertFalse(out.exists())
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test fun `an interrupted thread cancels too`() {
        Thread.currentThread().interrupt()
        try {
            assertThrows(CancellationException::class.java) {
                CheckpointConverter.convert(ckpt, config, out, {}, { false }, FakeEngine())
            }
        } finally {
            Thread.interrupted()
        }
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test fun `a native failure deletes the temp file and keeps the old output`() {
        out.writeText("old")
        val e = assertThrows(IOException::class.java) {
            CheckpointConverter.convert(ckpt, config, out, {}, { false }, FakeEngine(fail = IOException("disk full")))
        }
        assertEquals("disk full", e.message)
        assertEquals("old", out.readText())
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test fun `a bad config or missing checkpoint is an IOException before any conversion`() {
        val engine = FakeEngine()
        config.writeText("model:\n  depth: 1\n")
        val bad = assertThrows(IOException::class.java) {
            CheckpointConverter.convert(ckpt, config, out, {}, { false }, engine)
        }
        assertTrue(bad.message!!, bad.message!!.startsWith("Can't read the model config"))
        config.writeText(configText)
        val missing = assertThrows(IOException::class.java) {
            CheckpointConverter.convert(File(tmp.root, "nope.ckpt"), config, out, {}, { false }, engine)
        }
        assertTrue(missing.message!!.contains("not found"))
        assertEquals(null, engine.wroteTo)
    }
}
