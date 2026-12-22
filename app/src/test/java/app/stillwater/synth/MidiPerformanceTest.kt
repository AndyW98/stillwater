package app.stillwater.synth

import app.stillwater.midi.MidiParser
import app.stillwater.score.Meter
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** From the bytes of a file to what the synthesizer plays (#101, #105). */
class MidiPerformanceTest {
    private fun read(bytes: ByteArray) = MidiParser.parse(bytes)
    private val piano = sineRegion(Gen.VOL_ENV_RELEASE to -12_000)

    /** Renders [piece] and returns the audio, with the instruments it asked for. */
    private fun render(piece: Performance): Pair<FloatArray, List<Pair<Int, Int>>> {
        val asked = ArrayList<Pair<Int, Int>>()
        val audio = PerformanceAudio(Sequencer(piece, Synth(FakeSounds { b, p -> asked += b to p; listOf(piano) })), 0, 1.0)
        return FloatArray(audio.frames).also { audio.mixInto(0, it, 0, it.size) } to asked
    }

    @Test fun `tracks play together through a tempo change`() {
        val piece = read(MidiBytes.trio()).performance()
        // Three beats at 120, then beats of a second.
        assertEquals(4_500_000, piece.durationMicros)
        assertEquals(listOf(0L, 500_000, 1_000_000, 1_500_000, 2_500_000, 3_500_000), piece.beats.map { it.micros })
        assertEquals(listOf(0, 1, 2, 0, 1, 2), piece.beats.map { it.index })
        assertEquals(setOf(Meter(3, 4)), piece.beats.map { it.meter }.toSet())
        assertEquals(setOf(NoteUse(0, 73, 74, 80), NoteUse(0, 73, 78, 80), NoteUse(128, 0, 36, 80), NoteUse(128, 0, 42, 80)), piece.notes())
        val (audio, asked) = render(piece)
        assertEquals(setOf(0 to 73, 128 to 0), asked.toSet())
        assertEquals(74.0, audio.pitchNear(74.0, RATE / 2, RATE), 0.05)
        assertEquals("from the tempo change to the end", 78.0, audio.pitchNear(78.0, 3 * RATE, 4 * RATE), 0.05)
        assertEquals(0.0, audio.rms((4.6 * RATE).toInt()), 1e-6)
    }

    @Test fun `one track with every channel plays like separate tracks`() {
        val single = read(MidiBytes.file(0, track { program(0, 40, 2); on(0, 60, channel = 2); on(0, 64, channel = 3); off(480, 60, 2); off(0, 64, 3) }))
        val (audio, asked) = render(single.performance())
        assertEquals(listOf(0 to 40, 0 to 0), asked)
        assertTrue(audio.strength(hz(60), 2000, 20_000) > 0.05 && audio.strength(hz(64), 2000, 20_000) > 0.05)
    }

    @Test fun `an instrument chosen by a later track counts from the same moment`() {
        val file = read(MidiBytes.file(1, track { on(0, 60); off(480, 60) }, track { raw(0, 0xB0, 0, 8); program(0, 19) }))
        assertEquals(listOf(8 to 19), render(file.performance()).second)
    }

    @Test fun `beats follow the meters, in 6-8 and after a bar cut short`() {
        // 6/8 for one bar and two eighths, then 2/4; at 120 an eighth is 250 ms.
        val file = read(MidiBytes.file(0, track { meter(0, 6, 3); meter(8 * 240, 2, 2); on(0, 60); off(960, 60) }))
        val beats = file.performance().beats
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 0, 1, 0, 1), beats.map { it.index })
        assertEquals((0..8).map { it * 250_000L } + 2_500_000L, beats.map { it.micros })
        assertEquals(Meter(2, 4), beats.last().meter)
    }

    @Test fun `a file without a meter is in four, and one timed by the clock has no beats`() {
        val notes = track { on(0, 60); off(1920, 60) }
        assertEquals(listOf(0, 1, 2, 3), read(MidiBytes.file(0, notes)).performance().beats.map { it.index })
        // 25 frames a second, 40 ticks a frame: a tick is a millisecond.
        val clock = read(MidiBytes.file(0, notes, division = (0xE7 shl 8) or 40)).performance()
        assertTrue(clock.beats.isEmpty())
        assertEquals(1_920_000, clock.durationMicros)
    }

    @Test fun `independent patterns play one at a time`() {
        val file = read(MidiBytes.file(2, track { tempo(0, 1_000_000); on(0, 60); off(480, 60) }, track { on(0, 72); off(960, 72) }))
        assertEquals(1_000_000, file.performance(0).durationMicros)
        val second = file.performance(1)
        assertEquals(1_000_000, second.durationMicros)
        assertEquals(setOf(72), second.notes().map { it.key }.toSet())
        assertThrows(IllegalArgumentException::class.java) { file.performance() }
    }

    @Test fun `an absurdly long silence stays bounded`() {
        val file = read(MidiBytes.file(0, track { meter(0, 4, 7); on(0, 60); off(1, 60); repeat(40) { meta(0x0FFFFFFF, 6) } }, division = 32))
        assertTrue(file.performance().beats.size <= 200_000)
    }
}
