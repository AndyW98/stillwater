package app.stillwater.synth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class SynthTest {
    /** Notes that stop within 60 ms of being released, so a held one stands out. */
    private val plain = sineRegion(Gen.VOL_ENV_RELEASE to -4500)
    private fun synth(vararg regions: Region = arrayOf(plain), polyphony: Int = 96) = Synth(FakeSounds(*regions), polyphony = polyphony)
    private fun db(a: Double, b: Double) = 20 * log10(a / b)

    @Test fun `keys sound at their pitch`() {
        for (key in listOf(33, 60, 69, 93)) {
            val out = synth().also { it.noteOn(0, key, 100) }.play(22_050)
            assertEquals(key.toDouble(), out.pitchNear(key.toDouble(), 4000), 0.021)
        }
    }

    @Test fun `a chord sounds all its notes`() {
        val s = synth()
        val chord = listOf(48, 55, 60, 64, 67, 72)
        chord.forEach { s.noteOn(0, it, 100) }
        val out = s.play(RATE)
        assertEquals(6, s.activeVoices)
        for (k in chord) assertTrue("key $k", out.strength(hz(k), 2000) > 0.03)
        assertTrue(out.strength(hz(62), 2000) < 0.003)
    }

    @Test fun `louder strikes and volume follow the General MIDI curves`() {
        fun level(velocity: Int, volume: Int = 127, expression: Int = 127) = synth().run {
            control(0, 7, volume); control(0, 11, expression); noteOn(0, 69, velocity); play(10_000).rms(4000)
        }
        val full = level(127)
        assertEquals(40 * log10(64 / 127.0), db(level(64), full), 0.6)
        assertEquals(40 * log10(64 / 127.0), db(level(127, volume = 64), full), 0.2)
        assertEquals(40 * log10(32 / 127.0), db(level(127, expression = 32), full), 0.2)
        assertEquals(0.0, level(127, volume = 0), 1e-4)
    }

    @Test fun `volume changes a note that is already sounding`() {
        val s = synth().also { it.noteOn(0, 69, 100) }
        val before = s.play(10_000).rms(4000)
        s.control(0, 7, 50)
        assertEquals(40 * log10(0.5), db(s.play(10_000).rms(4000), before), 0.2)
    }

    @Test fun `a released note stops and a pedal holds it`() {
        val s = synth()
        s.noteOn(0, 69, 100); s.play(5000); s.noteOff(0, 69)
        s.play(8000)
        assertTrue(s.silent)

        s.control(0, 64, 127); s.noteOn(0, 69, 100); s.noteOff(0, 69)
        assertTrue(s.play(RATE).rms(RATE - 2000) > 0.03)
        s.control(0, 64, 0); s.play(8000)
        assertTrue(s.silent)
    }

    @Test fun `sostenuto holds only the keys that were down`() {
        val s = synth()
        s.noteOn(0, 60, 100); s.control(0, 66, 127); s.noteOn(0, 72, 100)
        s.noteOff(0, 60); s.noteOff(0, 72)
        val out = s.play(RATE)
        assertTrue(out.strength(hz(60), RATE / 2) > 0.05)
        assertTrue(out.strength(hz(72), RATE / 2) < 0.002)
        s.control(0, 66, 0); s.play(8000)
        assertTrue(s.silent)
    }

    @Test fun `each release ends one strike of a repeated key`() {
        val s = synth()
        s.noteOn(0, 69, 100); s.play(500); s.noteOn(0, 69, 100)
        s.noteOff(0, 69); s.play(8000)
        assertEquals(1, s.activeVoices)
        s.noteOff(0, 69); s.play(8000)
        assertTrue(s.silent)
    }

    @Test fun `pitch bend moves two semitones, or the range the piece sets`() {
        fun bent(range: Int?, value: Int) = synth().run {
            if (range != null) { control(0, 101, 0); control(0, 100, 0); control(0, 6, range) }
            pitchBend(0, value); noteOn(0, 69, 100); play(22_050)
        }
        assertEquals(71.0, bent(null, 8191).pitchNear(71.0, 4000), 0.021)
        assertEquals(68.0, bent(null, -4096).pitchNear(68.0, 4000), 0.021)
        assertEquals(81.0, bent(12, 8191).pitchNear(81.0, 4000), 0.021)
        val other = synth().run { pitchBend(1, 8191); noteOn(0, 69, 100); play(22_050) }
        assertEquals("another channel's bend", 69.0, other.pitchNear(69.0, 4000), 0.021)
    }

    @Test fun `program, bank and percussion choose the instrument`() {
        val asked = ArrayList<Pair<Int, Int>>()
        val s = Synth(FakeSounds { bank, program -> asked += bank to program; emptyList() })
        s.noteOn(0, 60, 1)
        s.program(0, 40); s.noteOn(0, 60, 1)
        s.control(0, 0, 8); s.noteOn(0, 60, 1) // the bank waits for a program change
        s.program(0, 41); s.noteOn(0, 60, 1)
        s.program(9, 25); s.noteOn(9, 38, 1)
        assertEquals(listOf(0 to 0, 0 to 40, 0 to 40, 8 to 41, 128 to 25), asked)
    }

    @Test fun `keys and velocities pick their own region`() {
        val s = synth(sineRegion(velocities = 0..63), sineRegion(Gen.COARSE_TUNE to 12, velocities = 64..127), sineRegion(keys = 0..10))
        s.noteOn(0, 60, 40)
        assertEquals(1, s.activeVoices)
        assertEquals(60.0, s.play(22_050).pitchNear(60.0, 4000), 0.021)
        s.control(0, 120, 0); s.play(4000); s.noteOn(0, 60, 90)
        assertEquals(72.0, s.play(22_050).pitchNear(72.0, 4000), 0.021)
    }

    @Test fun `a closed hi-hat cuts the open one`() {
        val s = synth(sineRegion(Gen.EXCLUSIVE_CLASS to 1))
        s.noteOn(9, 46, 100); s.play(3000); s.noteOn(9, 42, 100); s.play(3000)
        assertEquals(1, s.activeVoices)
    }

    @Test fun `beyond its polyphony the oldest notes go, without a click`() {
        val s = synth(polyphony = 8)
        for (k in 0 until 8) s.noteOn(0, 40 + 5 * k, 60)
        s.play(8000)
        val steady = s.play(8000).largestStep()
        s.noteOn(0, 80, 60)
        val out = s.play(8000)
        assertEquals(8, s.activeVoices)
        assertTrue("the oldest is gone", out.strength(hz(40), 3000) < 0.002)
        assertTrue("the next is not", out.strength(hz(45), 3000) > 0.005)
        assertTrue(out.largestStep() < steady * 1.6)
        repeat(500) { s.noteOn(it % 9, 30 + it % 60, 100) }
        assertTrue(s.activeVoices <= 8)
    }

    @Test fun `a very loud chord stays in range`() {
        val s = synth()
        for (k in 40..100) { s.noteOn(0, k, 127); s.noteOn(1, k, 127) }
        val out = s.play(RATE)
        assertTrue(out.all { it.isFinite() && it in -1f..1f })
    }

    @Test fun `all sound off, all notes off and reset controllers`() {
        val s = synth()
        s.noteOn(0, 60, 100); s.noteOn(1, 64, 100); s.control(0, 120, 0); s.play(3000)
        assertEquals("only that channel", 1, s.activeVoices)
        s.control(1, 64, 127); s.control(1, 123, 0); s.play(8000)
        assertEquals("the pedal still holds it", 1, s.activeVoices)
        s.control(1, 121, 0); s.play(8000)
        assertTrue(s.silent)
    }

    @Test fun `envelopes take the time they say`() {
        // One second to rise; then a fall towards silence at 100 dB in four seconds.
        val s = synth(sineRegion(Gen.VOL_ENV_ATTACK to 0, Gen.VOL_ENV_DECAY to 2400, Gen.VOL_ENV_SUSTAIN to 1000))
        s.noteOn(0, 69, 127)
        val out = s.play(3 * RATE)
        fun at(seconds: Double) = out.rms((seconds * RATE).toInt() - 500, (seconds * RATE).toInt() + 500)
        assertEquals(0.5, at(0.5) / at(1.0), 0.02)
        assertEquals(-25.0, db(at(2.5), at(1.5)), 0.5)
    }

    @Test fun `the filter takes the top off`() {
        fun level(cutoff: Int) = synth(sineRegion(Gen.FILTER_CUTOFF to cutoff)).run { noteOn(0, 93, 127); play(10_000).rms(4000) }
        // 1760 Hz through a filter an octave and two octaves below falls by about 12 dB for the extra octave.
        assertEquals(-12.0, db(level(6900), level(8100)), 1.5)
    }

    @Test fun `plain tones play every instrument and drum in tune`() {
        val s = Synth(PlainTones)
        s.program(0, 73); s.noteOn(0, 69, 100)
        assertEquals(69.0, s.play(22_050).pitchNear(69.0, 4000), 0.031)
        for (key in 35..81) {
            val drum = Synth(PlainTones).also { it.noteOn(9, key, 100) }
            assertTrue("drum $key", drum.play(4000).rms() > 0.003)
        }
    }
}
