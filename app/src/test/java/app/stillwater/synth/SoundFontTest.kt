package app.stillwater.synth

import app.stillwater.synth.SoundFontBuilder.Zone
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class SoundFontTest {
    private val ramp = ShortArray(400) { (it * 10).toShort() }
    private val other = ShortArray(300) { (-it).toShort() }
    private fun range(low: Int, high: Int) = low or (high shl 8)

    private fun builder() = SoundFontBuilder()
        .sample("ramp", ramp, 100, 300, rate = 22_050, root = 64, correction = -7)
        .sample("other", other, 10, 200)
        .instrument(
            Zone(listOf(Gen.VOL_ENV_RELEASE to -1000, Gen.FILTER_CUTOFF to 9000)), // defaults for the rest
            Zone(listOf(Gen.KEY_RANGE to range(0, 59), Gen.VOL_ENV_RELEASE to -500, Gen.SAMPLE_ID to 0)),
            Zone(listOf(Gen.KEY_RANGE to range(60, 127), Gen.SAMPLE_ID to 1)),
        )
        .instrument(Zone(listOf(Gen.SAMPLE_ID to 1), listOf(intArrayOf(0x0502, Gen.ATTENUATION, 400, 0, 0))))
        .preset("Piano", 0, 0, Zone(listOf(Gen.KEY_RANGE to range(20, 100), Gen.VOL_ENV_RELEASE to 200, Gen.SAMPLE_MODES to 1, Gen.INSTRUMENT to 0)))
        .preset("Strings", 0, 48, Zone(listOf(Gen.INSTRUMENT to 1)))
        .preset("Kit", 128, 0, Zone(listOf(Gen.INSTRUMENT to 1)))

    private fun read(bytes: ByteArray, decoder: SampleDecoder? = null) = SoundFont.read(ByteBuffer.wrap(bytes), decoder)

    @Test fun `zones combine as the standard says`() {
        val font = read(builder().bytes())
        assertEquals("Test set", font.name)
        assertEquals("Strings", font.presetName(0, 48))
        val (low, high) = font.regions(0, 0)
        assertEquals("ranges are intersected", 20..59, low.keys)
        assertEquals(60..100, high.keys)
        assertEquals("its own value replaces the instrument's default, the preset adds", -300, low.generators[Gen.VOL_ENV_RELEASE])
        assertEquals(-800, high.generators[Gen.VOL_ENV_RELEASE])
        assertEquals(9000, high.generators[Gen.FILTER_CUTOFF])
        assertEquals("a preset can't change how a sample loops", 0, low.generators[Gen.SAMPLE_MODES])
        assertEquals("unset values are the standard's", -12_000, low.generators[Gen.VOL_ENV_ATTACK])
        with(low.sample) { assertEquals(listOf(22_050, 64, -7, 100, 300), listOf(rate, rootKey, correctionCents, loopStart, loopEnd)) }
    }

    @Test fun `an instrument's modulator replaces the same standard one`() {
        val mods = read(builder().bytes()).regions(0, 48).single().modulators
        assertEquals(Modulator.DEFAULTS.size, mods.size)
        assertEquals(400, mods.single { it.source == 0x0502 }.amount)
    }

    @Test fun `only the samples a piece needs are loaded`() {
        val font = read(builder().bytes())
        val (low, high) = font.regions(0, 0)
        font.prepare(setOf(NoteUse(0, 0, 40, 90)))
        assertArrayEquals(ramp, low.sample.pcm)
        assertNull(high.sample.pcm)
        font.prepare(setOf(NoteUse(0, 0, 70, 90)))
        assertArrayEquals(other, high.sample.pcm)
    }

    @Test fun `a missing variation or kit falls back to the standard one`() {
        val font = read(builder().bytes())
        assertEquals(font.regions(0, 48), font.regions(8, 48))
        assertEquals(font.regions(128, 0), font.regions(128, 25))
        assertEquals("no such instrument at all: the first one", font.regions(0, 0), font.regions(0, 99))
    }

    @Test fun `compressed samples go through the decoder`() {
        val bytes = SoundFontBuilder(compressed = true)
            .sample("a", ByteArray(31) { 1 }, 5, 50).sample("b", ByteArray(17) { 2 }, 6, 60)
            .instrument(Zone(listOf(Gen.SAMPLE_ID to 1))).preset("P", 0, 0, Zone(listOf(Gen.INSTRUMENT to 0))).bytes()
        val asked = ArrayList<ByteArray>()
        val font = read(bytes) { asked += it; ShortArray(100) }
        font.prepare(setOf(NoteUse(0, 0, 60, 90)))
        assertArrayEquals(ByteArray(17) { 2 }, asked.single())
        val sample = font.regions(0, 0).single().sample
        assertEquals(100, sample.pcm!!.size)
        assertEquals("loop points count from the sample's start", 6 to 60, sample.loopStart to sample.loopEnd)
        assertThrows(SoundFontException::class.java) { read(bytes).prepare(setOf(NoteUse(0, 0, 60, 90))) }
    }

    @Test fun `a loop is completed when the decoder stops short of its end`() {
        val bytes = SoundFontBuilder(compressed = true).sample("a", ByteArray(31), 100, 500)
            .instrument(Zone(listOf(Gen.SAMPLE_MODES to 1, Gen.SAMPLE_ID to 0))).preset("P", 0, 0, Zone(listOf(Gen.INSTRUMENT to 0))).bytes()
        val font = read(bytes) { ShortArray(450) { i -> i.toShort() } }
        font.prepare(setOf(NoteUse(0, 0, 60, 90)))
        val pcm = font.regions(0, 0).single().sample.pcm!!
        assertEquals(500, pcm.size)
        assertEquals(listOf(449, 50, 99), listOf(449, 450, 499).map { pcm[it].toInt() })
        val synth = Synth(font)
        synth.noteOn(0, 60, 90); synth.play(RATE)
        assertEquals("still sounding", 1, synth.activeVoices)
    }

    @Test fun `damaged files fail cleanly`() {
        val good = builder().bytes()
        assertThrows(SoundFontException::class.java) { read(ByteArray(0)) }
        assertThrows(SoundFontException::class.java) { read("RIFF____WAVEfmt ".toByteArray()) }
        for (cut in good.indices step 37) assertThrows("cut at $cut", SoundFontException::class.java) { read(good.copyOf(cut)) }
        // Any single damaged byte either still reads or is reported; it never crashes or hangs the player.
        for (i in 12 until good.size step 3) {
            val bad = good.copyOf().also { it[i] = 0xFF.toByte() }
            try {
                val font = read(bad)
                font.prepare(setOf(NoteUse(0, 0, 40, 90), NoteUse(128, 0, 40, 90)))
                val synth = Synth(font)
                synth.noteOn(0, 40, 90); synth.noteOn(9, 40, 90)
                assertTrue("byte $i", synth.play(2000).all { it.isFinite() })
            } catch (_: SoundFontException) {
            }
        }
    }

    /** The set that ships, except for its audio: decoding Vorbis needs a device. */
    @Test fun `the bundled set has every General MIDI instrument and the drums`() {
        val font = read(File("src/main/assets/${BundledSounds.ASSET}").readBytes()) { ShortArray(8) }
        assertEquals("Acoustic Grand Piano", 128, (0..127).count { font.presetName(0, it) != null })
        for (program in 0..127) for (velocity in listOf(1, 64, 127)) {
            assertTrue("program $program", font.regions(0, program).any { it.matches(60, velocity) })
        }
        assertNotNull(font.presetName(128, 0))
        for (key in 35..81) assertTrue("drum $key", font.regions(128, 0).any { it.matches(key, 100) })
    }
}
