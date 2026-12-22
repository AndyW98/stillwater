package app.stillwater.midi

import app.stillwater.midi.MidiEvent.*
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.file
import app.stillwater.testing.MidiBytes.track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MidiTimelineTest {
    private fun parse(format: Int, vararg tracks: ByteArray, division: Int = 480) = MidiParser.parse(file(format, *tracks, division = division))

    @Test fun `without a tempo a quarter note is half a second`() {
        val t = parse(0, track { on(0, 60); off(960, 60) }).timeline()
        assertEquals(500_000L, t.microsAt(480))
        assertEquals(1_000_000L, t.durationMicros)
    }

    @Test fun `tempo changes apply from their tick, whichever track they are in`() {
        val t = parse(1, track { on(0, 60); off(1920, 60) }, track { tempo(480, 1_000_000); tempo(480, 250_000) }).timeline()
        assertEquals(listOf(0L, 500_000L, 1_000_000L, 1_500_000L, 1_750_000L, 2_000_000L), listOf(0L, 480, 720, 960, 1440, 1920).map(t::microsAt))
    }

    @Test fun `the last of several tempos at one tick wins`() {
        val t = parse(0, track { tempo(0, 1_000_000); tempo(0, 600_000); on(480, 60) }).timeline()
        assertEquals(600_000L, t.microsAt(480))
    }

    @Test fun `many tempo changes don't add up rounding errors`() {
        val t = parse(0, track { repeat(3_000) { tempo(1, 500_000 + it % 2) } }, division = 7).timeline()
        // Tick 0 to 1 has the default 500000; after that 500000 and 500001 alternate.
        assertEquals((500_000L * 3_000 + 1_499) / 7, t.microsAt(3_000))
    }

    @Test fun `time to tick is the last tick reached`() {
        val t = parse(1, MidiBytes.track { tempo(0, 500_000); tempo(480, 333_333); on(5000, 60) }).timeline()
        for (tick in 0L..2000L) assertEquals(tick, t.tickAt(t.microsAt(tick)))
        assertEquals(0L, t.tickAt(-5))
        assertEquals(479L, t.tickAt(499_999))
        assertEquals(480L, t.tickAt(500_000))
    }

    @Test fun `SMPTE time ignores tempo`() {
        val t = parse(0, track { tempo(0, 1_000_000); on(1000, 60) }, division = 0xE7 shl 8 or 40).timeline()
        assertEquals(1_000_000L, t.microsAt(1000))
        // 29 means 29.97 drop-frame: 30 frames take 1.001 s.
        val drop = parse(0, track { on(300, 60) }, division = 0xE3 shl 8 or 10).timeline()
        assertEquals(1_001_000L, drop.microsAt(300))
    }

    @Test fun `independent patterns each have their own time`() {
        val m = parse(2, track { tempo(0, 1_000_000); on(480, 60) }, track { on(480, 60) })
        assertEquals(1_000_000L, m.timeline(0).durationMicros)
        assertEquals(500_000L, m.timeline(1).durationMicros)
        assertThrows(IllegalArgumentException::class.java) { m.timeline() }
    }

    // ---- notes ----

    @Test fun `notes pair each key's first on with its first off`() {
        val n = parse(0, track { on(0, 60, 10); on(10, 60, 20); on(0, 64, 30, channel = 1); off(10, 60); off(10, 60); off(10, 64, channel = 1) }).tracks[0].notes()
        assertEquals(listOf(MidiNote(0, 60, 10, 0, 20), MidiNote(0, 60, 20, 10, 30), MidiNote(1, 64, 30, 10, 40)), n)
    }

    @Test fun `a note never released lasts to the end, and a stray release is ignored`() {
        val n = parse(0, track { off(0, 50); on(0, 60); meta(500, 6, "x".toByteArray()) }).tracks[0].notes()
        assertEquals(listOf(MidiNote(0, 60, 80, 0, 500)), n)
    }

    // ---- summary ----

    @Test fun `the summary names tracks, instruments, tempo and meter`() {
        val s = MidiParser.parse(MidiBytes.trio()).summary()
        assertEquals("Little Waltz", s.title)
        assertEquals(4_500L, s.durationMs) // 3 beats at 120, then 3 at 60
        assertEquals(listOf(Tempo(0, 500_000), Tempo(1440, 1_000_000)), s.tempos)
        assertEquals(listOf(TimeSignature(0, 3, 4)), s.meters)
        assertEquals(listOf(KeySignature(0, 2, false)), s.keys)
        assertEquals(4, s.noteCount)
        val (_, flute, kit) = s.tracks
        assertEquals(MidiTrackSummary(1, "Flute", listOf(0), listOf("Flute"), 2, 74, 78, null), flute)
        assertEquals(MidiTrackSummary(2, "Kit", listOf(9), listOf("Drums"), 2, 36, 42, null), kit)
    }

    @Test fun `an instrument set in another track still names the channel`() {
        val s = parse(1, track { program(0, 40, channel = 2) }, track { on(0, 60, channel = 2) }, track { on(0, 60, channel = 5) }).summary()
        assertEquals(listOf("Violin"), s.tracks[1].instruments)
        assertEquals(emptyList<String>(), s.tracks[2].instruments)
    }

    @Test fun `independent patterns are timed one by one`() {
        val s = parse(2, track { on(0, 60); off(480, 60) }, track { on(0, 60); off(960, 60) }).summary()
        assertNull(s.durationMs)
        assertNull(s.title)
        assertEquals(listOf(500L, 1000L), s.tracks.map { it.durationMs })
    }

    @Test fun `General MIDI has 128 instrument names`() {
        assertEquals(128, GeneralMidi.PROGRAMS.size)
        assertEquals(listOf("Acoustic Grand Piano", "Flute", "Gunshot"), listOf(0, 73, 127).map { GeneralMidi.PROGRAMS[it] })
    }
}
