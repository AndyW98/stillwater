package app.stillwater.isolation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BsRoformerConfigTest {
    private val realConfig = javaClass.getResource("/isolation/bs-roformer-config.yaml")!!.readText()

    @Test fun `the published 53-stem config gives the hyper-parameters the reference converter wrote`() {
        // Values as gguf-py read them from convert_to_gguf.py's output for this config (bs_roformer.*).
        val c = BsRoformerConfig.parse(realConfig)
        assertEquals(256, c.dim)
        assertEquals(12, c.depth)
        assertEquals(2048, c.stftNFft)
        assertEquals(512, c.stftHopLength)
        assertEquals(2048, c.stftWinLength)
        assertEquals(false, c.stftNormalized)
        assertEquals(true, c.zeroDc) // not in the config: the converter's default
        assertEquals(53, c.numStems)
        assertEquals(true, c.stereo)
        assertEquals(44_100, c.sampleRate) // not in model: the default
        assertEquals(1, c.timeTransformerDepth)
        assertEquals(1, c.freqTransformerDepth)
        assertEquals(0, c.linearTransformerDepth)
        assertEquals(2, c.maskEstimatorDepth)
        assertEquals(64, c.dimHead)
        assertEquals(8, c.heads)
        assertEquals(2, c.mlpExpansionFactor)
        assertEquals(false, c.skipConnection)
        assertEquals(882_000, c.defaultChunkSize) // inference.chunk_size wins over audio.chunk_size
        assertEquals(2, c.defaultNumOverlap)
        assertEquals(62, c.freqsPerBands.size)
        assertEquals(1025, c.freqsPerBands.sum())
        assertEquals(BsRoformerConfig.DEFAULT_FREQS_PER_BANDS, c.freqsPerBands)
        assertEquals(listOf(2, 2), c.freqsPerBands.take(2))
        assertEquals(listOf(128, 129), c.freqsPerBands.takeLast(2))
    }

    @Test fun `native params use the layout the JNI bridge reads`() {
        val c = BsRoformerConfig.parse(realConfig)
        assertArrayEquals(
            intArrayOf(256, 12, 2048, 512, 2048, 0, 1, 53, 1, 44_100, 1, 1, 0, 2, 64, 8, 2, 0, 882_000, 2),
            c.nativeParams(),
        )
    }

    @Test fun `missing keys take the reference converter's defaults`() {
        val c = BsRoformerConfig.parse("model:\n  dim: 128\n  depth: 4\n")
        assertEquals(BsRoformerConfig(dim = 128, depth = 4), c)
        assertEquals(441, c.stftHopLength)
        assertEquals(352_800, c.defaultChunkSize)
        assertEquals(0, c.defaultNumOverlap)
        assertEquals(1025, c.freqsPerBands.sum())
    }

    @Test fun `audio chunk size is the fallback for the inference one`() {
        val c = BsRoformerConfig.parse("audio:\n  chunk_size: 441000\nmodel:\n  dim: 1\n  depth: 1\ninference:\n  num_overlap: 4\n")
        assertEquals(441_000, c.defaultChunkSize)
        assertEquals(4, c.defaultNumOverlap)
    }

    @Test fun `bad configs fail with a message naming the key`() {
        fun message(yaml: String) = assertThrows(IllegalArgumentException::class.java) { BsRoformerConfig.parse(yaml) }.message!!
        assertTrue(message("audio:\n  n_fft: 2048\n").contains("model"))
        assertTrue(message("model:\n  depth: 1\n").contains("model.dim"))
        assertTrue(message("model:\n  dim: 1.5\n  depth: 1\n").contains("model.dim"))
        assertTrue(message("model:\n  dim: 1\n  depth: 1\n  stereo: 2\n").contains("model.stereo"))
        assertTrue(message("model:\n  dim: 1\n  depth: 1\n  freqs_per_bands: [1, 2]\n").contains("add up to 3"))
        assertTrue(message("model:\n  dim: 1\n  depth: 1\n  freqs_per_bands: [a]\n").contains("freqs_per_bands"))
    }

    @Test fun `yaml reader handles tuples, compact and flow sequences, comments and scalars`() {
        val yaml = """
            # leading comment
            a:
              tuple: !!python/tuple
                - 1
                - 2
              compact:
              - 3
              - 4.5
              flow: [ 'x', "y z",
                7 ]
              nested:
                deeper: true # trailing comment
              flags: [True, off, no, YES, ~, null]
              text: hann_window
              hash: "a # not a comment"
            b: -12
            c:
        """.trimIndent()
        val root = ConfigYaml.parse(yaml)
        @Suppress("UNCHECKED_CAST") val a = root["a"] as Map<String, Any?>
        assertEquals(listOf(1L, 2L), a["tuple"])
        assertEquals(listOf(3L, 4.5), a["compact"])
        assertEquals(listOf("x", "y z", 7L), a["flow"])
        assertEquals(mapOf("deeper" to true), a["nested"])
        assertEquals(listOf(true, false, false, true, null, null), a["flags"])
        assertEquals("hann_window", a["text"])
        assertEquals("a # not a comment", a["hash"])
        assertEquals(-12L, root["b"])
        assertTrue(root.containsKey("c"))
        assertNull(root["c"])
    }

    @Test fun `yaml reader rejects what it does not understand`() {
        assertThrows(ConfigYamlException::class.java) { ConfigYaml.parse("a:\n  b: 1\n   c: 2\n") }
        assertThrows(ConfigYamlException::class.java) { ConfigYaml.parse("a: [1, 2\n") }
        assertThrows(ConfigYamlException::class.java) { ConfigYaml.parse("a: {b: 1}\n") }
        assertThrows(ConfigYamlException::class.java) { ConfigYaml.parse("a:\n  - b: 1\n") }
    }
}
