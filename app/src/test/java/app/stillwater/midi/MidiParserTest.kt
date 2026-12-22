package app.stillwater.midi

import app.stillwater.midi.MidiEvent.*
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.bytes
import app.stillwater.testing.MidiBytes.chunk
import app.stillwater.testing.MidiBytes.file
import app.stillwater.testing.MidiBytes.header
import app.stillwater.testing.MidiBytes.track
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MidiParserTest {
    private fun events(body: ByteArray) = MidiParser.parse(file(0, body)).tracks.single().events
    private fun fails(data: ByteArray, limits: MidiLimits = MidiLimits()) =
        assertThrows(MidiFormatException::class.java) { MidiParser.parse(data, limits) }.message!!

    // ---- structure ----

    @Test fun `format 0 is one track holding every channel`() {
        val m = MidiParser.parse(file(0, track { on(0, 60); on(0, 64, channel = 3); off(480, 60); off(0, 64, channel = 3) }, division = 96))
        assertEquals(MidiFormat.SINGLE_TRACK, m.format)
        assertEquals(MidiDivision.Ppq(96), m.division)
        assertEquals(
            listOf(NoteOn(0, 0, 60, 80), NoteOn(0, 3, 64, 80), NoteOff(480, 0, 60, 64), NoteOff(480, 3, 64, 64)),
            m.tracks.single().events,
        )
        assertEquals(480L, m.tracks.single().endTick)
        assertEquals(emptyList<String>(), m.warnings)
    }

    @Test fun `format 1 keeps its tracks apart, in order`() {
        val m = MidiParser.parse(MidiBytes.trio())
        assertEquals(MidiFormat.SIMULTANEOUS, m.format)
        assertEquals(listOf("Little Waltz", "Flute", "Kit"), m.tracks.map { t -> t.events.filterIsInstance<Text>().first().text })
        assertEquals(emptyList<String>(), m.warnings)
    }

    @Test fun `format 2 patterns stay independent`() {
        val m = MidiParser.parse(file(2, track { on(0, 60); off(480, 60) }, track { on(0, 72); off(960, 72) }))
        assertEquals(MidiFormat.INDEPENDENT, m.format)
        assertEquals(listOf(480L, 960L), m.tracks.map { it.endTick })
    }

    @Test fun `SMPTE divisions are frames and ticks per frame`() {
        for ((byte, fps) in listOf(0xE8 to 24, 0xE7 to 25, 0xE3 to 29, 0xE2 to 30)) {
            val m = MidiParser.parse(file(0, track { }, division = byte shl 8 or 40))
            assertEquals(MidiDivision.Smpte(fps, 40), m.division)
        }
    }

    @Test fun `unknown chunks and a longer header are skipped`() {
        val longHeader = chunk("MThd", bytes(0, 0, 0, 1, 0, 96, 1, 2, 3))
        val m = MidiParser.parse(longHeader + chunk("XFIH", bytes(1, 2, 3)) + chunk("MTrk", track { on(0, 60) }))
        assertEquals(listOf(NoteOn(0, 0, 60, 80)), m.tracks.single().events)
        assertEquals(emptyList<String>(), m.warnings)
    }

    // ---- events ----

    @Test fun `running status repeats the last channel message, also across meta events`() {
        val e = events(track { raw(0, 0x91, 60, 80); raw(10, 62, 81); meta(0, 6, "A".toByteArray()); raw(10, 60, 0) })
        assertEquals(listOf(NoteOn(0, 1, 60, 80), NoteOn(10, 1, 62, 81), Text(10, Text.MARKER, "A"), NoteOff(20, 1, 60, 0)), e)
    }

    @Test fun `variable length times use up to four bytes`() {
        val e = events(track { on(0x7F, 1); on(0x80, 2); on(0x3FFF, 3); on(0x4000, 4); on(0x0FFFFFFF, 5) })
        assertEquals(listOf(0x7FL, 0xFFL, 0x40FEL, 0x80FEL, 0x100080FDL), e.map { it.tick })
    }

    @Test fun `every channel message is read`() {
        val e = events(track {
            raw(0, 0xA2, 60, 5); raw(0, 0xB2, 64, 127); raw(0, 0xC2, 40); raw(0, 0xD2, 9)
            raw(0, 0xE2, 0, 0x40); raw(0, 0xE2, 0, 0); raw(0, 0xE2, 0x7F, 0x7F)
        })
        assertEquals(
            listOf(
                KeyPressure(0, 2, 60, 5), ControlChange(0, 2, 64, 127), ProgramChange(0, 2, 40), ChannelPressure(0, 2, 9),
                PitchBend(0, 2, 0), PitchBend(0, 2, -8192), PitchBend(0, 2, 8191),
            ),
            e,
        )
    }

    @Test fun `tempo, meter and key are read`() {
        val e = events(track { tempo(0, 500_000); meter(0, 6, 3); key(0, -3, true) })
        assertEquals(listOf(Tempo(0, 500_000), TimeSignature(0, 6, 8), KeySignature(0, -3, true)), e)
        assertEquals(120.0, (e[0] as Tempo).bpm, 0.0)
    }

    @Test fun `impossible tempo, meter and key values are kept as raw data, never used`() {
        val e = events(track {
            tempo(0, 0); meta(0, 0x51, bytes(1)); meter(0, 0, 2); meter(0, 4, 200); key(0, 12, false); meta(0, 0x59, bytes(0, 7))
        })
        assertTrue(e.all { it is Meta })
        assertEquals(6, e.size)
    }

    @Test fun `SysEx in both forms and unknown meta events keep their bytes`() {
        val e = events(track { raw(0, 0xF0, 3, 0x7E, 0x09, 0xF7); raw(5, 0xF7, 2, 1, 2); meta(0, 0x7F, bytes(9, 200)) })
        val (a, b) = e.filterIsInstance<SysEx>()
        assertEquals(listOf(false, true), listOf(a.continuation, b.continuation))
        assertArrayEquals(bytes(0x7E, 0x09, 0xF7), a.data)
        assertArrayEquals(bytes(1, 2), b.data)
        assertArrayEquals(bytes(9, 200), (e[2] as Meta).data)
    }

    @Test fun `text is UTF-8, or Latin-1 when it isn't valid UTF-8`() {
        val e = events(track { meta(0, 3, "Flöte".toByteArray()); meta(0, 3, "Flöte".toByteArray(Charsets.ISO_8859_1)); meta(0, 3, bytes(65, 0)) })
        assertEquals(listOf("Flöte", "Flöte", "A"), e.map { (it as Text).text })
    }

    // ---- damage ----

    @Test fun `files that aren't MIDI are refused`() {
        for (junk in listOf(ByteArray(0), "MThd".toByteArray(), "%PDF-1.7 something longer".toByteArray(), ByteArray(64))) {
            assertEquals("This isn't a MIDI file", fails(junk))
        }
    }

    @Test fun `headers that can't be played are refused`() {
        val t = track { on(0, 60) }
        assertEquals("This MIDI file uses format 3, which isn't supported", fails(file(3, t)))
        assertEquals("This MIDI file has no valid timing", fails(file(0, t, division = 0)))
        assertEquals("This MIDI file has no valid timing", fails(file(0, t, division = 0xE800)))
        assertEquals("This MIDI file has no valid timing", fails(file(0, t, division = 0x9C28)))
        assertEquals("This MIDI file has no tracks", fails(header(1, 2)))
    }

    @Test fun `a cut-off file keeps what could be read and says so`() {
        val whole = MidiBytes.trio()
        val m = MidiParser.parse(whole.copyOf(whole.size - 12))
        assertEquals(3, m.tracks.size)
        assertEquals(listOf(NoteOn(0, 9, 36, 80), NoteOff(240, 9, 36, 64)), m.tracks[2].events.filterIsInstance<Channel>().take(2))
        assertEquals(listOf("Track 3 is damaged; only its beginning could be read"), m.warnings)
    }

    @Test fun `a damaged track doesn't take the others with it`() {
        val good = track { on(0, 72); off(480, 72) }
        val bad = listOf(
            track(end = false) { on(0, 60); raw(0, 0xF4) }, // a status that can't appear in a file
            track(end = false) { on(0, 60); raw(0, 0x90, 60, 200) }, // data byte out of range
            track(end = false) { on(0, 60); out.write(bytes(0xFF, 0xFF, 0xFF, 0xFF, 0x7F)) }, // time too long
            track(end = false) { on(0, 60); raw(0, 0xFF, 1, 100) }, // text longer than the track
        )
        for (b in bad) {
            val m = MidiParser.parse(file(1, b, good))
            assertEquals(listOf(NoteOn(0, 0, 60, 80)), m.tracks[0].events)
            assertEquals(2, m.tracks[1].events.size)
            assertEquals(listOf("Track 1 is damaged; only its beginning could be read"), m.warnings)
        }
    }

    @Test fun `a file with nothing readable in it is refused`() {
        assertEquals("This MIDI file is damaged and can't be read", fails(file(0, bytes(0, 60, 80))))
    }

    @Test fun `a missing end or track is noted`() {
        val m = MidiParser.parse(header(1, 2) + chunk("MTrk", track(end = false) { on(0, 60); off(100, 60) }))
        assertEquals(100L, m.tracks.single().endTick)
        assertEquals(listOf("The file says it has 2 tracks, but 1 was found"), m.warnings)
    }

    // ---- limits ----

    @Test fun `size, event and track limits stop huge files`() {
        val body = track { repeat(20) { on(1, 60) } }
        assertEquals("This MIDI file is too large to open", fails(file(0, body), MidiLimits(maxBytes = 50)))
        assertEquals("This MIDI file has too many events to open", fails(file(0, body), MidiLimits(maxEvents = 19)))
        assertEquals("This MIDI file has too many tracks to open", fails(file(1, body, body, body), MidiLimits(maxTracks = 2)))
        assertEquals(20, MidiParser.parse(file(0, body), MidiLimits(maxEvents = 20)).tracks[0].events.size)
    }

    @Test fun `a stream is not read past the size limit`() {
        var served = 0L
        val endless = object : java.io.InputStream() {
            override fun read(): Int { served++; return 0 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { served += len; return len }
        }
        assertThrows(MidiFormatException::class.java) { MidiParser.read(endless, MidiLimits(maxBytes = 100_000)) }
        assertTrue("$served", served < 200_000)
    }

    @Test fun `declared lengths never drive allocation`() {
        // A SysEx, a text and a chunk that each claim to be far bigger than the file.
        for (type in listOf(intArrayOf(0xF0), intArrayOf(0xFF, 1))) {
            val m = MidiParser.parse(file(0, track(end = false) { on(0, 60); raw(0, *type, 0xFF, 0xFF, 0xFF, 0x7F) }))
            assertEquals(1, m.tracks[0].events.size)
        }
        val m = MidiParser.parse(header(0, 1) + chunk("MTrk", track { on(0, 60) }, length = -1))
        assertEquals(1, m.tracks[0].events.size)
    }

    @Test fun `times that could overflow end the track`() {
        val m = MidiParser.parse(file(0, track { repeat(400) { on(0x0FFFFFFF, 60) } }))
        assertTrue(m.tracks[0].endTick <= MidiParser.MAX_TICK)
        assertEquals(1, m.warnings.size)
        assertTrue(m.timeline().durationMicros > 0)
    }

    @Test fun `a large but reasonable file opens`() {
        val m = MidiParser.parse(file(0, track { repeat(100_000) { on(1, it % 128); off(1, it % 128) } }))
        assertEquals(200_000, m.tracks[0].events.size)
        assertEquals(100_000, m.tracks[0].notes().size)
    }

    @Test fun `random damage never crashes the reader`() {
        val random = Random(99)
        val seed = MidiBytes.trio()
        var opened = 0
        repeat(20_000) {
            val data = seed.copyOf(if (random.nextInt(4) == 0) random.nextInt(seed.size + 1) else seed.size)
            repeat(1 + random.nextInt(6)) { if (data.isNotEmpty()) data[random.nextInt(data.size)] = random.nextInt(256).toByte() }
            try {
                MidiParser.parse(data).summary()
                opened++
            } catch (_: MidiFormatException) {
                // the only failure callers have to handle
            }
        }
        assertTrue("$opened", opened in 1..19_999)
    }
}
