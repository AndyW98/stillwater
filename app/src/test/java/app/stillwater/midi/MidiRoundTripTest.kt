package app.stillwater.midi

import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.bytes
import app.stillwater.testing.MidiBytes.track
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * What survives reading a file and writing it again (#104). Sharing and saving never do this: they copy the stored
 * bytes. It matters to anything that edits a file, so what a rewrite does change is pinned here as well.
 */
class MidiRoundTripTest {
    private fun rewrite(data: ByteArray) = MidiWriter.write(MidiParser.parse(data))

    /** SysEx and Meta hold arrays, which don't compare by content. */
    private fun plain(e: MidiEvent): Any = when (e) {
        is MidiEvent.SysEx -> listOf("sysex", e.tick, e.continuation, e.data.toList())
        is MidiEvent.Meta -> listOf("meta", e.tick, e.type, e.data.toList())
        else -> e
    }

    private fun assertSameMusic(data: ByteArray) {
        val before = MidiParser.parse(data)
        val written = MidiWriter.write(before)
        val after = MidiParser.parse(written)
        assertEquals(before.format, after.format)
        assertEquals(before.division, after.division)
        assertEquals(before.tracks.map { it.endTick }, after.tracks.map { it.endTick })
        assertEquals(before.tracks.map { it.events.map(::plain) }, after.tracks.map { it.events.map(::plain) })
        assertEquals(emptyList<String>(), after.warnings)
        val scopes = if (before.format == MidiFormat.INDEPENDENT) before.tracks.indices.toList() else listOf(null)
        scopes.forEach { scope ->
            val (old, new) = before.timeline(scope) to after.timeline(scope)
            assertEquals(old.durationMicros, new.durationMicros)
            before.tracks.flatMap { it.events }.forEach { assertEquals(old.microsAt(it.tick), new.microsAt(it.tick)) }
        }
        assertArrayEquals("writing again changes nothing more", written, rewrite(written))
    }

    @Test fun `tracks that play together keep their notes and time`() = assertSameMusic(MidiBytes.trio())

    @Test fun `one track with chords, drums and tempo and meter changes`() = assertSameMusic(MidiBytes.file(0, track {
        meter(0, 7, 3); key(0, -3, true); tempo(0, 333_333)
        on(0, 60); on(0, 64); on(0, 67); on(0, 36, channel = 9)
        off(100, 36, channel = 9); tempo(140, 1_234_567); meter(0, 2, 2)
        off(240, 60); off(0, 64); off(1, 67)
        on(0, 60, 1); on(0, 60, 127); off(5, 60); off(5, 60) // the same key twice at once
    }))

    @Test fun `separate patterns stay separate, each with its own tempo`() = assertSameMusic(MidiBytes.file(
        2, track { tempo(0, 400_000); on(0, 60); off(480, 60) }, track { tempo(0, 900_000); on(0, 62); off(4_800, 62) },
    ))

    @Test fun `files timed by the clock keep their frame rate`() {
        for (fps in listOf(24, 25, 29, 30)) {
            assertSameMusic(MidiBytes.file(0, track { on(0, 60); off(1_000, 60) }, division = (256 - fps shl 8) or 80))
        }
    }

    @Test fun `controllers, bends, pressure, system messages and unknown data are kept in order`() = assertSameMusic(MidiBytes.file(1, track {
        raw(0, 0xB0, 64, 127); raw(0, 0xE0, 0x7F, 0x7F); raw(3, 0xA0, 60, 12); raw(0, 0xD0, 99); program(0, 127)
        raw(0, 0xF0, 3, 0x7E, 0x09, 0xF7); raw(2, 0xF7, 2, 0xF3, 0x01)
        meta(0, 0x21, bytes(3)); meta(0, 0x7F, bytes(0x43, 0, 1)); meta(0, 5, "là".toByteArray())
        meta(0, 0x51, bytes(0, 0, 0)) // an impossible tempo stays as stored
        raw(0x0FFFFFFF, 0xB0, 64, 0)
    }))

    @Test fun `silence after the last note is kept`() {
        val after = MidiParser.parse(rewrite(MidiBytes.file(0, track { on(0, 60); off(480, 60); meta(1_440, 1) })))
        assertEquals(1_920L, after.tracks.single().endTick)
    }

    // What a rewrite changes.

    @Test fun `shortened messages are written out in full, with the same notes`() {
        val data = MidiBytes.file(0, track { raw(0, 0x90, 60, 80); raw(480, 60, 0); raw(0, 62, 80); raw(480, 62, 0) })
        assertSameMusic(data)
        assertFalse("not the same bytes", data.contentEquals(rewrite(data)))
    }

    @Test fun `text that isn't UTF-8 reads the same but is stored as UTF-8`() {
        val data = MidiBytes.file(0, track { meta(0, 3, "Fl\u00FBte".toByteArray(Charsets.ISO_8859_1)) })
        assertSameMusic(data)
        assertFalse(data.contentEquals(rewrite(data)))
    }

    @Test fun `chunks other programs add are left out`() {
        val body = track { on(0, 60); off(480, 60) }
        val plain = MidiBytes.file(0, body)
        assertArrayEquals(plain, rewrite(MidiBytes.header(0, 1) + MidiBytes.chunk("XFIH", bytes(1, 2, 3)) + MidiBytes.chunk("MTrk", body)))
    }

    @Test fun `a file that claims one track but has two is refused, not merged`() {
        val file = MidiParser.parse(MidiBytes.file(0, track { on(0, 60); off(1, 60) }, track { on(0, 62); off(1, 62) }))
        assertThrows(IllegalArgumentException::class.java) { MidiWriter.write(file) }
    }
}
