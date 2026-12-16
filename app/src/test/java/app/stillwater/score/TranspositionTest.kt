package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playback transposition (#108) and per-part instrument metadata and overrides (#124). */
class TranspositionTest {
    private fun note(step: Char, octave: Int, dur: Int = 6, extra: String = "") =
        "<note>$extra<pitch><step>$step</step><octave>$octave</octave></pitch><duration>$dur</duration></note>"

    private fun drum(dur: Int = 6) = "<note><unpitched><display-step>C</display-step><display-octave>5</display-octave></unpitched><duration>$dur</duration></note>"

    /** One part: [transpose] is the inner XML of `<transpose>` (or null for none). */
    private fun part(id: String, name: String, body: String, transpose: String? = null, midi: String = "", extraAttrs: String = "") =
        Triple(
            "<score-part id=\"$id\"><part-name>$name</part-name><part-abbreviation>${name.take(2)}.</part-abbreviation>" +
                "<score-instrument id=\"$id-I1\"><instrument-name>$name</instrument-name></score-instrument>$midi</score-part>",
            "<part id=\"$id\"><measure number=\"1\"><attributes><divisions>6</divisions><time><beats>4</beats><beat-type>4</beat-type></time>" +
                "${transpose?.let { "<transpose>$it</transpose>" }.orEmpty()}$extraAttrs<clef><sign>G</sign><line>2</line></clef></attributes>$body</measure></part>",
            id,
        )

    private fun score(vararg parts: Triple<String, String, String>): MusicXmlScore = MusicXmlScore.parse(
        "<?xml version=\"1.0\"?><score-partwise version=\"4.0\"><part-list>${parts.joinToString("") { it.first }}</part-list>" +
            parts.joinToString("") { it.second } + "</score-partwise>",
    )

    private fun plan(
        s: MusicXmlScore, t: ScoreTransposition = ScoreTransposition(), concert: Boolean = true,
        from: Int = 0, loop: LoopRange? = null, bpm: Int = 120, voice: PracticeVoice? = null, accompaniment: Boolean = false,
    ) = ScorePlayback.plan(
        s, bpm, concert, from, countIn = false, metronome = false, loop = loop, voice = voice,
        accompaniment = accompaniment, transposition = t,
    )

    private fun pitches(s: MusicXmlScore, t: ScoreTransposition = ScoreTransposition(), concert: Boolean = true) =
        plan(s, t, concert).tones.map { it.midi }

    private val tenor = ScoreTransposition().withPart(0, PartOverride(soundingSemitones = InstrumentPreset.B_FLAT_TENOR.semitones))
    private fun single(body: String, transpose: String? = null, name: String = "Sax") = score(part("P1", name, body, transpose))

    @Test fun `presets sound in the written-to-sounding direction`() {
        assertEquals(0, InstrumentPreset.CONCERT_C.semitones)
        assertEquals(-2, InstrumentPreset.B_FLAT.semitones)
        assertEquals(-9, InstrumentPreset.E_FLAT_ALTO.semitones)
        assertEquals(-14, InstrumentPreset.B_FLAT_TENOR.semitones)
        assertEquals(-7, InstrumentPreset.F_HORN.semitones)
        assertEquals(-21, InstrumentPreset.E_FLAT_BARITONE.semitones)
        assertEquals("Sounding −2 (B♭)", soundingLabel(-2))
        assertEquals("Sounding at concert pitch", soundingLabel(0))
        assertEquals("Sounding +5 semitones", soundingLabel(5))
    }

    @Test fun `tenor sax written C5 sounds B-flat 3 when the file has no transpose`() {
        val s = single(note('C', 5))
        assertEquals(listOf(72), pitches(s))
        assertEquals(listOf(58), pitches(s, tenor))
    }

    @Test fun `choosing the instrument the file already declares does not transpose twice`() {
        val s = single(note('C', 5), "<diatonic>-1</diatonic><chromatic>-2</chromatic><octave-change>-1</octave-change>")
        assertEquals(-14, s.partInstruments().single().metadataSemitones)
        assertEquals(listOf(58), pitches(s)) // the file alone
        assertEquals(listOf(58), pitches(s, tenor)) // the matching preset: still one transposition
        // A user adjustment adds to the metadata.
        assertEquals(listOf(57), pitches(s, ScoreTransposition(adjustment = -1)))
        assertEquals(listOf(60), pitches(s, ScoreTransposition(adjustment = 2)))
    }

    @Test fun `a score already at concert pitch is not moved and can be treated as an instrument`() {
        val s = single(note('C', 4))
        assertNull(s.partInstruments().single().metadataSemitones)
        assertEquals(listOf(60), pitches(s))
        val concertOverride = ScoreTransposition().withPart(0, PartOverride(soundingSemitones = 0))
        assertEquals(listOf(60), pitches(s, concertOverride))
        // Concert C overrides a file that says otherwise.
        val flat = single(note('C', 4), "<chromatic>-2</chromatic>")
        assertEquals(listOf(58), pitches(flat))
        assertEquals(listOf(60), pitches(flat, concertOverride))
    }

    @Test fun `manual adjustment moves every pitched note and is clamped to plus or minus 24`() {
        val s = single(note('C', 4) + note('E', 4))
        assertEquals(listOf(62, 66), pitches(s, ScoreTransposition(adjustment = 2)))
        assertEquals(listOf(48, 52), pitches(s, ScoreTransposition(adjustment = -12)))
        assertEquals(24, ScoreTransposition().withAdjustment(99).adjustment)
        assertEquals(-24, ScoreTransposition().withAdjustment(-99).adjustment)
    }

    @Test fun `reset to original restores the file's own pitches`() {
        val s = single(note('C', 4))
        val changed = ScoreTransposition(adjustment = 5).withPart(0, PartOverride(soundingSemitones = -9))
        assertFalse(changed.isOriginal)
        assertEquals(listOf(56), pitches(s, changed))
        assertTrue(ScoreTransposition().isOriginal)
        assertEquals(listOf(60), pitches(s, ScoreTransposition()))
    }

    @Test fun `percussion is never transposed and unpitched notes are not sounded`() {
        val s = score(
            part("P1", "Flute", note('C', 4)),
            part("P2", "Drums", drum() + note('C', 4), midi = "<midi-instrument id=\"P2-I1\"><midi-channel>10</midi-channel></midi-instrument>"),
        )
        val instruments = s.partInstruments()
        assertFalse(instruments[0].percussion)
        assertTrue(instruments[1].percussion)
        val t = ScoreTransposition(adjustment = 7).withPart(1, PartOverride(soundingSemitones = -9))
        assertEquals(0, t.effectiveFor(instruments[1], 1))
        val drums = PracticeVoice(1, "1")
        assertEquals(listOf(60), plan(s, t, voice = drums).tones.map { it.midi }) // the pitch-less hit makes no tone; the other is not moved
        assertEquals(listOf(67), plan(s, t, voice = PracticeVoice(0, "1")).tones.map { it.midi })
    }

    @Test fun `notes pushed outside the MIDI range are left out and counted`() {
        val s = single(note('C', 0) + note('C', 4)) // MIDI 12 and 60
        val low = plan(s, ScoreTransposition(adjustment = -24))
        assertEquals(listOf(36), low.tones.map { it.midi })
        assertEquals(1, low.outOfRange)
        assertEquals(0, plan(s).outOfRange)
        val high = plan(single(note('G', 9)), ScoreTransposition(adjustment = 24)) // G9 = 127
        assertTrue(high.tones.isEmpty())
        assertEquals(1, high.outOfRange)
    }

    @Test fun `chords sound transposed together`() {
        val s = single(note('C', 4) + note('E', 4, extra = "<chord/>") + note('G', 4, extra = "<chord/>"))
        assertEquals(listOf(46, 50, 53), pitches(s, ScoreTransposition(adjustment = -14)).sorted())
    }

    @Test fun `seeking and loops sound the same transposed pitches`() {
        val bar = note('C', 5, 24)
        val s = score(
            Triple(
                "<score-part id=\"P1\"><part-name>Sax</part-name></score-part>",
                "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>6</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>$bar</measure>" +
                    "<measure number=\"2\">${note('D', 5, 24)}</measure><measure number=\"3\">${note('E', 5, 24)}</measure></part>",
                "P1",
            ),
        )
        assertEquals(listOf(58, 60, 62), pitches(s, tenor))
        assertEquals(listOf(60, 62), plan(s, tenor, from = 1).tones.map { it.midi })
        val looped = plan(s, tenor, from = 1, loop = LoopRange(1, 2))
        assertEquals(listOf(60, 62), looped.tones.map { it.midi })
        // A different tempo only re-times the notes.
        assertEquals(pitches(s, tenor), plan(s, tenor, bpm = 60).tones.map { it.midi })
    }

    @Test fun `a transposition set while playing re-plans from the same place`() {
        val audio = object : PcmPlayer {
            var starts = 0
            override fun start(pcm: ShortArray, onDone: () -> Unit) { starts++ }
            override fun pause() {}
            override fun resume() {}
            override fun stop() {}
            override fun positionMs() = 0L
        }
        val s = single(note('C', 5, 24))
        val session = PlayAlongSession(ScorePlayer(audio), LinkedScore("x", "", s, null))
        assertTrue(session.playPause())
        assertEquals(1, audio.starts)
        session.setTransposition { it.withAdjustment(-2) }
        assertEquals(2, audio.starts) // took effect at once
        assertEquals(-2, session.soundingOffset())
    }

    @Test fun `written pitch mode keeps the file's transposition out but still applies the adjustment`() {
        val s = single(note('C', 5), "<chromatic>-2</chromatic>")
        assertEquals(listOf(70), pitches(s, concert = true))
        assertEquals(listOf(72), pitches(s, concert = false))
        assertEquals(listOf(71), pitches(s, ScoreTransposition(adjustment = -1), concert = false))
    }

    // ---- #124: reading instrument metadata

    @Test fun `a single part's instrument data is read as the file states it`() {
        val s = score(
            part(
                "P1", "Tenor Saxophone", note('C', 5), "<diatonic>-1</diatonic><chromatic>-2</chromatic><octave-change>-1</octave-change>",
                midi = "<midi-instrument id=\"P1-I1\"><midi-channel>3</midi-channel><midi-program>67</midi-program></midi-instrument>",
            ),
        )
        val p = s.partInstruments().single()
        assertEquals("Tenor Saxophone", p.name)
        assertEquals("Te.", p.abbreviation)
        assertEquals("P1-I1", p.instrumentId)
        assertEquals("Tenor Saxophone", p.instrumentName)
        assertEquals(3, p.midiChannel)
        assertEquals(67, p.midiProgram)
        assertEquals(-1, p.diatonic)
        assertEquals(-2, p.chromatic)
        assertEquals(-1, p.octaveChange)
        assertEquals(-14, p.metadataSemitones)
        assertEquals(listOf("G clef, line 2"), p.clefs)
        assertEquals(1, p.staves)
        assertFalse(p.percussion)
        assertTrue(p.writtenTransposeText().contains("sound −14"))
    }

    @Test fun `missing metadata is null, never guessed`() {
        val s = MusicXmlScore.parse(
            "<?xml version=\"1.0\"?><score-partwise><part-list><score-part id=\"P1\"><part-name></part-name></score-part></part-list>" +
                "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>6</divisions></attributes>${note('C', 4)}</measure></part></score-partwise>",
        )
        val p = s.partInstruments().single()
        assertNull(p.name)
        assertNull(p.abbreviation)
        assertNull(p.instrumentId)
        assertNull(p.instrumentName)
        assertNull(p.midiChannel)
        assertNull(p.midiProgram)
        assertNull(p.diatonic)
        assertNull(p.chromatic)
        assertNull(p.metadataSemitones)
        assertTrue(p.clefs.isEmpty())
        assertEquals("Not set", p.writtenTransposeText())
        assertEquals("Part 1", p.displayName)
    }

    @Test fun `a multi-part score has instrument data for each part`() {
        val s = score(
            part("P1", "Flute", note('C', 5)),
            part("P2", "Clarinet in B♭", note('C', 5), "<diatonic>-1</diatonic><chromatic>-2</chromatic>"),
            part("P3", "Piano", note('C', 3), extraAttrs = "<staves>2</staves>"),
        )
        val parts = s.partInstruments()
        assertEquals(listOf("Flute", "Clarinet in B♭", "Piano"), parts.map { it.name })
        assertEquals(listOf(null, -2, null), parts.map { it.metadataSemitones })
        assertEquals(listOf(1, 1, 2), parts.map { it.staves })
        assertEquals(listOf(0, 1, 2), parts.map { it.index })
    }

    @Test fun `viewing instrument data leaves the score file text untouched`() {
        val xml = "<?xml version=\"1.0\"?><score-partwise><part-list><score-part id=\"P1\"><part-name>X</part-name></score-part></part-list>" +
            "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>6</divisions><transpose><chromatic>-2</chromatic></transpose></attributes>${note('C', 4)}</measure></part></score-partwise>"
        val s = MusicXmlScore.parse(xml)
        val before = s.toXml()
        s.partInstruments()
        plan(s, tenor)
        assertEquals(before, s.toXml())
        assertTrue(before.contains("<chromatic>-2</chromatic>"))
    }

    // ---- #124: overrides

    @Test fun `an override of the part feeds playback and its program, and reset returns to the imported values`() {
        val s = score(
            part(
                "P1", "Sax", note('C', 5), "<chromatic>-2</chromatic>",
                midi = "<midi-instrument id=\"P1-I1\"><midi-program>66</midi-program></midi-instrument>",
            ),
        )
        val inst = s.partInstruments().single()
        val edited = ScoreTransposition().withPart(0, PartOverride(soundingSemitones = -9, midiProgram = 66 + 1))
        assertEquals(-9, edited.effectiveFor(inst, 0))
        assertEquals(67, edited.program(0, inst.midiProgram))
        assertEquals(listOf(63), pitches(s, edited))
        val reset = edited.withoutPart(0)
        assertEquals(66, reset.program(0, inst.midiProgram))
        assertEquals(listOf(70), pitches(s, reset))
        assertTrue(reset.isOriginal)
        // An override with nothing set is the same as none.
        assertTrue(edited.withPart(0, PartOverride()).isOriginal)
    }

    @Test fun `the saved text round-trips and unreadable text means no transposition`() {
        val t = ScoreTransposition(adjustment = -3)
            .withPart(0, PartOverride(soundingSemitones = -14))
            .withPart(2, PartOverride(midiProgram = 12))
            .withPart(3, PartOverride(-2, 66))
        assertEquals(t, ScoreTransposition.decode(t.encode()))
        assertEquals(ScoreTransposition(), ScoreTransposition.decode(ScoreTransposition().encode()))
        assertEquals(ScoreTransposition(), ScoreTransposition.decode(null))
        assertEquals(ScoreTransposition(), ScoreTransposition.decode("garbage"))
        assertEquals(ScoreTransposition(), ScoreTransposition.decode("2|1|"))
    }

    private class MemoryStore : TranspositionStore {
        val saved = mutableMapOf<String, ScoreTransposition>()
        override fun load(scoreKey: String) = saved[scoreKey] ?: ScoreTransposition()
        override fun save(scoreKey: String, transposition: ScoreTransposition) {
            if (transposition.isOriginal) saved.remove(scoreKey) else saved[scoreKey] = transposition
        }
    }

    private fun newSession(s: MusicXmlScore) = PlayAlongSession(
        ScorePlayer(object : PcmPlayer {
            override fun start(pcm: ShortArray, onDone: () -> Unit) {}
            override fun pause() {}
            override fun resume() {}
            override fun stop() {}
            override fun positionMs() = 0L
        }),
        LinkedScore("x", "", s, null),
    )

    @Test fun `a score's transposition persists per score and is restored into a new session`() {
        val s = single(note('C', 5))
        val store = MemoryStore()
        val first = newSession(s)
        first.setTransposition { tenor.withAdjustment(1) }
        store.save("score-1", first.settings.value.transposition)

        val reopened = newSession(s)
        assertTrue(reopened.settings.value.transposition.isOriginal)
        reopened.restoreTransposition(store.load("score-1"))
        assertEquals(tenor.withAdjustment(1), reopened.settings.value.transposition)
        assertEquals(-13, reopened.soundingOffset())
        // Another score is unaffected, and resetting clears what was saved.
        assertTrue(store.load("score-2").isOriginal)
        reopened.setTransposition { ScoreTransposition() }
        store.save("score-1", reopened.settings.value.transposition)
        assertTrue(store.load("score-1").isOriginal)
        assertEquals(0, reopened.soundingOffset())
    }
}
