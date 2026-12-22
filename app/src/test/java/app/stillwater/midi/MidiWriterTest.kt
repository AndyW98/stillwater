package app.stillwater.midi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The bytes of a written Standard MIDI File (#97), checked against the format rather than against our own parser. */
class MidiWriterTest {
    private fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02X".format(it) }

    private fun file(vararg tracks: MidiTrack, format: MidiFormat = MidiFormat.SIMULTANEOUS, division: MidiDivision = MidiDivision.Ppq(480)) =
        MidiFile(format, division, tracks.toList())

    @Test fun `a file has a header and one chunk per track`() {
        val bytes = MidiWriter.write(file(
            MidiTrack(listOf(MidiEvent.Tempo(0, 500_000), MidiEvent.TimeSignature(0, 6, 8)), 0),
            MidiTrack(listOf(MidiEvent.ProgramChange(0, 1, 40), MidiEvent.NoteOn(0, 1, 60, 80), MidiEvent.NoteOff(480, 1, 60)), 960),
        ))
        assertEquals(
            "4D 54 68 64 00 00 00 06 00 01 00 02 01 E0 " +
                "4D 54 72 6B 00 00 00 13 00 FF 51 03 07 A1 20 00 FF 58 04 06 03 18 08 00 FF 2F 00 " +
                "4D 54 72 6B 00 00 00 11 00 C1 28 00 91 3C 50 83 60 81 3C 00 83 60 FF 2F 00",
            hex(bytes),
        )
    }

    @Test fun `delta times use as many bytes as they need`() {
        fun gap(tick: Long): String {
            val bytes = MidiWriter.write(file(MidiTrack(listOf(MidiEvent.ProgramChange(tick, 0, 0)), tick)))
            return hex(bytes.copyOfRange(22, bytes.size - 6))
        }
        assertEquals("7F", gap(0x7F))
        assertEquals("81 00", gap(0x80))
        assertEquals("FF 7F", gap(0x3FFF))
        assertEquals("81 80 00", gap(0x4000))
        assertEquals("FF FF FF 7F", gap(0xFFFFFFF))
        assertThrows(IllegalArgumentException::class.java) { gap(0x10000000) }
    }

    @Test fun `every event kind is written in its own form`() {
        fun one(event: MidiEvent): String {
            val bytes = MidiWriter.write(file(MidiTrack(listOf(event), 0)))
            return hex(bytes.copyOfRange(23, bytes.size - 4))
        }
        assertEquals("A2 3C 40", one(MidiEvent.KeyPressure(0, 2, 60, 64)))
        assertEquals("B2 07 64", one(MidiEvent.ControlChange(0, 2, 7, 100)))
        assertEquals("D2 40", one(MidiEvent.ChannelPressure(0, 2, 64)))
        assertEquals("E0 00 40", one(MidiEvent.PitchBend(0, 0, 0)))
        assertEquals("E0 00 00", one(MidiEvent.PitchBend(0, 0, -8192)))
        assertEquals("E0 7F 7F", one(MidiEvent.PitchBend(0, 0, 8191)))
        assertEquals("FF 59 02 FD 01", one(MidiEvent.KeySignature(0, -3, minor = true)))
        assertEquals("FF 03 04 42 E2 99 AD", one(MidiEvent.Text(0, MidiEvent.Text.TRACK_NAME, "B♭")))
        assertEquals("F0 02 7E F7", one(MidiEvent.SysEx(0, false, byteArrayOf(0x7E, 0xF7.toByte()))))
        assertEquals("FF 21 01 00", one(MidiEvent.Meta(0, 0x21, byteArrayOf(0))))
    }

    @Test fun `SMPTE time is written as a negative frame rate`() {
        val bytes = MidiWriter.write(file(MidiTrack(emptyList(), 0), format = MidiFormat.SINGLE_TRACK, division = MidiDivision.Smpte(25, 40)))
        assertEquals("E7 28", hex(bytes.copyOfRange(12, 14)))
    }

    @Test fun `values that don't fit are refused, never truncated`() {
        listOf(
            MidiEvent.NoteOn(0, 16, 60, 80), MidiEvent.NoteOn(0, 0, 128, 80), MidiEvent.Tempo(0, 0x1000000),
            MidiEvent.TimeSignature(0, 4, 6), MidiEvent.TimeSignature(0, 256, 4), MidiEvent.PitchBend(0, 0, 8192),
        ).forEach { event ->
            assertThrows("$event", IllegalArgumentException::class.java) { MidiWriter.write(file(MidiTrack(listOf(event), 0))) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MidiWriter.write(file(MidiTrack(listOf(MidiEvent.ProgramChange(10, 0, 0), MidiEvent.ProgramChange(5, 0, 0)), 10)))
        }
    }
}
