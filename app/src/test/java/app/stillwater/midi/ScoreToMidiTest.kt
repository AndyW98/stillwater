package app.stillwater.midi

import app.stillwater.midi.ScoreToMidi.TICKS_PER_QUARTER
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PartOverride
import app.stillwater.score.ScoreTransposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a score sounds like as MIDI (#97): timing, tempo, metre, parts, and saying what was left out. */
class ScoreToMidiTest {
    private val q = TICKS_PER_QUARTER.toLong()

    /** Durations are in twelfths of a quarter, so triplets are exact. */
    private fun note(pitch: String, dur: Int = 12, extra: String = "", voice: Int = 1, chord: Boolean = false): String {
        val alter = when { '#' in pitch -> "<alter>1</alter>"; 'b' in pitch -> "<alter>-1</alter>"; else -> "" }
        return "<note>${if (chord) "<chord/>" else ""}<pitch><step>${pitch.first()}</step>$alter<octave>${pitch.last()}</octave></pitch>" +
            "<duration>$dur</duration>${if ("<tie " in extra) extra else ""}<voice>$voice</voice>${if ("<tie " in extra) "" else extra}</note>"
    }
    private fun rest(dur: Int = 12) = "<note><rest/><duration>$dur</duration><voice>1</voice></note>"
    private val divisions = "<attributes><divisions>12</divisions></attributes>"
    private fun time(beats: Int, type: Int) = "<attributes><divisions>12</divisions><time><beats>$beats</beats><beat-type>$type</beat-type></time></attributes>"
    private fun tempo(bpm: String) = "<direction><direction-type><words>x</words></direction-type><sound tempo=\"$bpm\"/></direction>"
    private fun dynamic(mark: String) = "<direction><direction-type><dynamics><$mark/></dynamics></direction-type></direction>"

    private fun score(vararg parts: List<String>, header: (Int) -> String = { "<part-name>Part ${it + 1}</part-name>" }) = MusicXmlScore.parse(
        "<score-partwise version=\"4.0\"><part-list>" +
            parts.indices.joinToString("") { "<score-part id=\"P${it + 1}\">${header(it)}</score-part>" } + "</part-list>" +
            parts.withIndex().joinToString("") { (i, measures) ->
                "<part id=\"P${i + 1}\">" + measures.withIndex().joinToString("") { (m, body) -> "<measure number=\"${m + 1}\">$body</measure>" } + "</part>"
            } + "</score-partwise>",
    )

    private fun midi(score: MusicXmlScore, t: ScoreTransposition = ScoreTransposition()) = ScoreToMidi.convert(score, t)
    private fun midi(vararg measures: String) = midi(score(measures.toList()))

    /** (key, start, end) of each note in track [track], in quarters, pairing each note-on with the next note-off of its key. */
    private fun ScoreMidi.notes(track: Int = 1): List<Triple<Int, Double, Double>> {
        val open = HashMap<Pair<Int, Int>, Long>()
        val out = ArrayList<Triple<Int, Double, Double>>()
        file.tracks[track].events.forEach { e ->
            when (e) {
                is MidiEvent.NoteOn -> assertEquals("key ${e.key} restarted while sounding", null, open.put(e.channel to e.key, e.tick))
                is MidiEvent.NoteOff -> {
                    val on = checkNotNull(open.remove(e.channel to e.key)) { "note-off without a note-on" }
                    assertTrue("a note must last", e.tick > on)
                    out += Triple(e.key, on / q.toDouble(), e.tick / q.toDouble())
                }
                else -> Unit
            }
        }
        assertTrue("a note never ends", open.isEmpty())
        return out.sortedWith(compareBy({ it.second }, { it.first }))
    }
    private fun ScoreMidi.tempos() = file.tracks[0].events.filterIsInstance<MidiEvent.Tempo>().map { it.tick / q.toDouble() to Math.round(it.bpm).toInt() }
    private fun ScoreMidi.meters() = file.tracks[0].events.filterIsInstance<MidiEvent.TimeSignature>().map { Triple(it.tick / q.toDouble(), it.numerator, it.denominator) }
    private fun ScoreMidi.velocities(track: Int = 1) = file.tracks[track].events.filterIsInstance<MidiEvent.NoteOn>().map { it.velocity }

    @Test fun `notes and rests keep their place and length`() {
        val m = midi(divisions + note("C4") + rest() + note("E4", 24), note("G4", 24) + rest(24))
        assertEquals(listOf(Triple(60, 0.0, 1.0), Triple(64, 2.0, 4.0), Triple(67, 4.0, 6.0)), m.notes())
        assertEquals("the closing rest is kept", 8 * q, m.file.tracks[1].endTick)
        assertEquals(2, m.measures)
    }

    @Test fun `triplets and chords are exact`() {
        val m = midi(divisions + note("C4", 4) + note("D4", 4) + note("E4", 4) + note("C4") + note("E4", chord = true) + note("G4", chord = true) + rest(24))
        assertEquals(listOf(0.0, 1 / 3.0, 2 / 3.0, 1.0, 1.0, 1.0), m.notes().map { it.second })
        assertEquals(listOf(60, 62, 64, 60, 64, 67), m.notes().map { it.first })
    }

    @Test fun `tied notes sound once, across a barline too`() {
        val m = midi(divisions + rest(36) + note("C4", extra = "<tie type=\"start\"/>"), note("C4", 24, "<tie type=\"stop\"/>") + note("C4", 24))
        assertEquals(listOf(Triple(60, 3.0, 6.0), Triple(60, 6.0, 8.0)), m.notes())
    }

    @Test fun `the same pitch in two voices is one sounding note at a time`() {
        val backup = "<backup><duration>48</duration></backup>"
        val m = midi(divisions + note("C4", 48) + backup + note("C4", voice = 2) + note("D4", voice = 2) + note("C4", voice = 2) + note("D4", voice = 2))
        assertEquals(listOf(60 to 0.0, 62 to 1.0, 60 to 2.0, 62 to 3.0), m.notes().map { it.first to it.second })
        assertEquals("the held note still ends where it is written", 4.0, m.notes()[2].third, 0.0)
    }

    @Test fun `written tempo changes are followed, a metronome mark included`() {
        val mark = "<direction><direction-type><metronome><beat-unit>quarter</beat-unit><beat-unit-dot/><per-minute>c. 60</per-minute></metronome></direction-type></direction>"
        val m = midi(divisions + tempo("90") + note("C4", 24) + tempo("120.0") + note("C4", 24), mark + note("C4", 48))
        assertEquals(listOf(0.0 to 90, 2.0 to 120, 4.0 to 90), m.tempos())
    }

    @Test fun `a score with no tempo uses the app's default and says so`() {
        val m = midi(divisions + note("C4", 48))
        assertEquals(listOf(0.0 to 100), m.tempos())
        assertTrue(m.warnings.any { "No tempo" in it })
        assertTrue(midi(divisions + tempo("90") + note("C4", 48)).warnings.none { "tempo" in it })
    }

    @Test fun `metre changes and a pickup bar keep the bar lines in place`() {
        val m = midi(time(4, 4) + note("C4"), note("C4", 48), time(6, 8) + note("C4", 36), note("C4", 36))
        assertEquals(listOf(Triple(0.0, 1, 4), Triple(1.0, 4, 4), Triple(5.0, 6, 8)), m.meters())
    }

    @Test fun `repeats are written out, with the tempo of the bar gone back to`() {
        val back = "<barline location=\"right\"><repeat direction=\"backward\"/></barline>"
        val m = midi(divisions + tempo("90") + note("C4", 48), tempo("60") + note("D4", 48) + back, note("E4", 48))
        assertEquals(listOf(60, 62, 60, 62, 64), m.notes().map { it.first })
        assertEquals(listOf(0.0 to 90, 4.0 to 60, 8.0 to 90, 12.0 to 60), m.tempos())
        assertEquals(5, m.measures)
    }

    @Test fun `a tie into a repeated bar doesn't join notes that aren't next to each other`() {
        val back = "<barline location=\"right\"><repeat direction=\"backward\"/></barline>"
        val m = midi(divisions + note("C4", 48, "<tie type=\"start\"/>") + back, note("C4", 48, "<tie type=\"stop\"/>"))
        assertEquals(listOf(0.0 to 4.0, 4.0 to 12.0), m.notes().map { it.second to it.third })
    }

    @Test fun `each part gets a track, channel, name and sound`() {
        val s = score(listOf(divisions + note("C5", 48)), listOf(divisions + note("C3", 48))) { i ->
            if (i == 0) "<part-name>Violin</part-name><score-instrument id=\"I1\"><instrument-name>Violin</instrument-name></score-instrument>" +
                "<midi-instrument id=\"I1\"><midi-channel>1</midi-channel><midi-program>41</midi-program></midi-instrument>"
            else "<part-name>Cello</part-name>"
        }
        val m = midi(s)
        assertEquals(3, m.file.tracks.size)
        assertEquals(MidiFormat.SIMULTANEOUS, m.file.format)
        assertEquals(listOf("Violin", "Cello"), m.file.tracks.drop(1).map { t -> t.events.filterIsInstance<MidiEvent.Text>().single().text })
        assertEquals(listOf(0, 1), m.file.tracks.drop(1).map { t -> t.events.filterIsInstance<MidiEvent.NoteOn>().single().channel })
        assertEquals(listOf(MidiEvent.ProgramChange(0, 0, 40)), m.file.tracks[1].events.filterIsInstance<MidiEvent.ProgramChange>())
        assertTrue(m.file.tracks[2].events.none { it is MidiEvent.ProgramChange })
        assertTrue(m.warnings.any { "Cello" in it && "piano" in it })
        assertTrue(m.warnings.none { "Violin" in it })
    }

    @Test fun `melodic parts never land on the percussion channel`() {
        val m = midi(score(*Array(17) { listOf(divisions + note("C4", 48)) }))
        val channels = m.file.tracks.drop(1).map { t -> t.events.filterIsInstance<MidiEvent.NoteOn>().single().channel }
        assertTrue(MIDI_PERCUSSION_CHANNEL !in channels)
        assertEquals(15, channels.toSet().size)
        assertTrue(m.warnings.any { "15" in it })
    }

    @Test fun `drums use the percussion channel and the sounds the file names`() {
        fun hit(id: String) = "<note><unpitched><display-step>C</display-step><display-octave>5</display-octave></unpitched><duration>12</duration><instrument id=\"$id\"/><voice>1</voice></note>"
        val s = score(listOf(divisions + hit("K") + hit("S") + hit("?") + rest())) {
            "<part-name>Drums</part-name><score-instrument id=\"K\"><instrument-name>Kick</instrument-name></score-instrument>" +
                "<score-instrument id=\"S\"><instrument-name>Snare</instrument-name></score-instrument>" +
                "<midi-instrument id=\"K\"><midi-channel>10</midi-channel><midi-unpitched>37</midi-unpitched></midi-instrument>" +
                "<midi-instrument id=\"S\"><midi-channel>10</midi-channel><midi-unpitched>39</midi-unpitched></midi-instrument>"
        }
        val m = midi(s, ScoreTransposition(adjustment = 5))
        assertEquals("never transposed", listOf(36, 38), m.notes().map { it.first })
        assertTrue(m.file.tracks[1].events.filterIsInstance<MidiEvent.NoteOn>().all { it.channel == MIDI_PERCUSSION_CHANNEL })
        assertTrue(m.warnings.any { "1 percussion note" in it })
    }

    @Test fun `a transposing part sounds at concert pitch, or as set in playback`() {
        val clarinet = "<attributes><divisions>12</divisions><transpose><diatonic>-1</diatonic><chromatic>-2</chromatic></transpose></attributes>"
        val s = score(listOf(clarinet + note("D4", 48)))
        assertEquals(60, midi(s).notes().single().first)
        assertEquals(62, midi(s, ScoreTransposition(adjustment = 2)).notes().single().first)
        assertEquals(59, midi(s, ScoreTransposition(parts = mapOf(0 to PartOverride(-3, 72)))).notes().single().first)
    }

    @Test fun `alternative lines export only the one that plays`() {
        val s = MusicXmlScore.parse(score(listOf(divisions + note("C4", 48)), listOf(divisions + note("C5", 48))).toXml().replace(
            "<part-list>", "<identification><miscellaneous><miscellaneous-field name=\"${app.stillwater.score.StaffLayout.FIELD}\">" +
                "${app.stillwater.score.StaffLayoutKind.ALTERNATIVES.wire}</miscellaneous-field></miscellaneous></identification><part-list>",
        ))
        val m = midi(s)
        assertEquals(2, m.file.tracks.size)
        assertEquals(60, m.notes().single().first)
        assertTrue(m.warnings.any { "alternative" in it })
    }

    @Test fun `dynamics set how hard notes are struck`() {
        val m = midi(divisions + note("C4") + dynamic("p") + note("C4") + dynamic("ff") + note("C4", 24))
        assertEquals(listOf(80, 49, 112), m.velocities())
    }

    @Test fun `what MIDI leaves out is reported`() {
        val grace = "<note><grace/><pitch><step>B</step><octave>4</octave></pitch><voice>1</voice></note>"
        val quarterTone = "<note><pitch><step>C</step><alter>0.5</alter><octave>4</octave></pitch><duration>12</duration><voice>1</voice></note>"
        val trill = note("C4", extra = "<notations><ornaments><trill-mark/></ornaments></notations>")
        val m = midi(divisions + grace + grace + quarterTone + trill + rest(24))
        assertEquals(2, m.notes().size)
        assertTrue(m.warnings.any { "2 grace notes" in it })
        assertTrue(m.warnings.any { "Quarter tones" in it })
        assertTrue(m.warnings.any { "ornaments" in it })
        assertTrue(midi(divisions + tempo("90") + note("C4", 48)).warnings.none { "grace" in it || "tone" in it || "ornament" in it })
    }

    @Test fun `notes transposed out of range are left out and counted`() {
        val m = midi(score(listOf(divisions + note("C4", 24) + note("G9", 24))), ScoreTransposition(adjustment = 2))
        assertEquals(1, m.notes().size)
        assertTrue(m.warnings.any { "1 note " in it && "range" in it })
    }

    @Test fun `a score with nothing to play is an error, not an empty file`() {
        assertThrows(ScoreToMidiException::class.java) { midi(divisions + rest(48)) }
    }

    @Test fun `a score that repeats without bound is refused`() {
        val back = "<barline location=\"right\"><repeat direction=\"backward\" times=\"1000000\"/></barline>"
        assertThrows(ScoreToMidiException::class.java) { midi(divisions + note("C4", 48) + back) }
    }

    @Test fun `a written export reads back as the same music`() {
        val m = midi(time(3, 4) + tempo("96") + note("C4", 4) + note("E4", 4) + note("G4", 4) + dynamic("f") + note("C5", 24), time(6, 8) + note("B4", 36))
        val read = MidiParser.parse(MidiWriter.write(m.file))
        assertEquals(m.file, read)
    }
}
