package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeVoicesTest {
    private class FakeAudio : PcmPlayer {
        var starts = 0
        var pos = 0L
        override fun start(pcm: ShortArray, onDone: () -> Unit) { starts++; pos = 0 }
        override fun pause() {}
        override fun resume() {}
        override fun stop() {}
        override fun positionMs() = pos
    }

    @Test fun `a cue note keeps its time in the voice but does not sound`() {
        val cue = "<note><cue/><pitch><step>B</step><octave>4</octave></pitch><duration>4</duration><voice>1</voice></note>"
        val score = score("<measure number=\"1\">$attributes$cue${note("D", 4, 4)}</measure>")
        assertEquals(listOf(ToneEvent(500, 500, 62)), plan(score).tones)
    }

    @Test fun `choosing a position while paused keeps the chosen voice, and only paused or stopped taps count`() {
        // The clarinet's voice 2 rests in bars 1 and 3 and plays F G in bar 2.
        val score = score(
            """
            <measure number="1">$attributes${note("C", 4, 16)}<backup><duration>16</duration></backup><forward><duration>16</duration><voice>2</voice></forward></measure>
            <measure number="2">${note("D", 4, 16)}<backup><duration>16</duration></backup>${note("F", 4, 8, voice = "2")}${note("G", 4, 8, voice = "2")}</measure>
            <measure number="3">${note("E", 4, 16)}<backup><duration>16</duration></backup><forward><duration>16</duration><voice>2</voice></forward></measure>
            """,
        )
        val audio = FakeAudio()
        val session = PlayAlongSession(ScorePlayer(audio), LinkedScore("x", "", score, null))
        session.updateSettings { it.copy(tempo = 120, voice = PracticeVoice(0, "2"), skipRests = true) }
        assertTrue(session.hasRestBars)
        // Skip rests follows voice 2: choosing bar 1 starts at bar 2.
        assertEquals(1 to 0.0, session.select(0))
        assertTrue(session.playPause())
        session.playPause() // pause
        assertEquals(1 to 0.5, session.select(1, 0.5)) // the G
        assertEquals(1, audio.starts)
        session.playPause()
        assertEquals(2, audio.starts)
        assertEquals(1 to 0.5, session.position())
        assertNull("a tap while playing doesn't seek", session.select(0))
        assertEquals(2, audio.starts)
        assertEquals(PracticeVoice(0, "2"), session.settings.value.voice)
    }

    @Test fun `the default is the first part and a second voice can be practised on its own`() {
        val score = duet()
        val voices = score.practiceScore().choices
        assertEquals(listOf("Clarinet · Voice 1", "Clarinet · Voice 2", "Bassoon"), voices.map { it.label })

        assertEquals(listOf(ToneEvent(0, 500, 58), ToneEvent(1000, 500, 65)), plan(score).tones)
        val secondVoice = PracticeVoice(part = 0, voice = "2")
        assertEquals(listOf(ToneEvent(500, 500, 62)), plan(score, secondVoice).tones)
        assertEquals(listOf(ToneEvent(500, 500, 64)), plan(score, secondVoice, concert = false).tones)
    }

    @Test fun `a grand-staff part plays both staves by default and either staff on its own`() {
        val score = grandStaff()
        assertEquals(listOf("Piano · Staff 1", "Piano · Staff 2"), score.practiceScore().choices.map { it.label })

        // Both hands sound together when no staff has been chosen (#112).
        assertEquals(setOf(PracticeVoice(0, "1"), PracticeVoice(0, "2")), score.practiceScore().focusVoices())
        assertEquals(listOf(72, 48), plan(score).tones.map { it.midi })

        // Choosing the lower staff plays only that staff.
        assertEquals(listOf(48), plan(score, PracticeVoice(0, "2")).tones.map { it.midi })
    }

    @Test fun `one MusicXML voice numbered alike on both piano staves can still be isolated by staff`() {
        val score = score(
            """
            <measure number="1">$attributes
              ${note("C", 5, 4, staff = 1)}
              <backup><duration>4</duration></backup>
              ${note("C", 3, 4, staff = 2)}
            </measure>
            """,
            firstName = "Piano",
        )
        val bottom = PracticeVoice(0, "1", staff = 2)
        assertEquals(listOf(72, 48), plan(score).tones.map { it.midi })
        assertEquals(listOf(48), plan(score, bottom).tones.map { it.midi })
        assertEquals(listOf(72, 48), plan(score, bottom, accompaniment = true).tones.map { it.midi })
        assertEquals(1f, plan(score, bottom, accompaniment = true).tones.last().gain)
    }

    @Test fun `a bracketed imported score plays the ensemble as a group`() {
        val score = score(
            """<measure number="1">$attributes${note("C", 5, 4)}</measure>""",
            """<measure number="1">$attributes${note("C", 3, 4)}</measure>""",
            group = true,
        )
        assertEquals("All parts", score.practiceScore().defaultGroupLabel)
        assertEquals(listOf(72, 48), plan(score).tones.map { it.midi })
    }

    @Test fun `rendered staff offsets include earlier empty declared staves`() {
        val score = score(
            """<measure number="1">$attributes<attributes><staves>2</staves></attributes>${note("C", 5, 4)}</measure>""",
            """<measure number="1">$attributes${note("C", 3, 4)}</measure>""",
            group = true,
        )
        val session = PlayAlongSession(ScorePlayer(FakeAudio()), LinkedScore("x", "", score, null))
        assertEquals(2, session.renderedStaffIndex(PracticeVoice(1, "1")))
    }

    @Test fun `the highlight advances during an unwritten silent bar on the chosen staff`() {
        val score = score(
            """<measure number="1">$attributes${note("C", 5, 4)}</measure>
                <measure number="2">${note("D", 5, 4)}</measure>""",
            """<measure number="1">$attributes${note("C", 3, 4)}</measure>
                <measure number="2"><forward><duration>4</duration></forward></measure>""",
        )
        val audio = FakeAudio()
        val session = PlayAlongSession(ScorePlayer(audio), LinkedScore("x", "", score, null))
        session.updateSettings { it.copy(tempo = 120, voice = PracticeVoice(1, "1")) }
        assertTrue(session.playPause())
        audio.pos = 500
        assertEquals(1, session.step()?.measure)
    }

    @Test fun `alternative parts keep the top part as the default`() {
        val score = score(
            """<measure number="1">$attributes${note("C", 5, 4)}</measure>""",
            """<measure number="1">$attributes${note("C", 3, 4)}</measure>""",
        )
        assertEquals(setOf(PracticeVoice(0, "1")), score.practiceScore().focusVoices())
        assertEquals(listOf(72), plan(score).tones.map { it.midi })
        assertEquals(listOf(48), plan(score, PracticeVoice(1, "1")).tones.map { it.midi })
    }

    @Test fun `skip rests follows every staff of a grand staff`() {
        val score = score(
            """
            <measure number="1">$attributes
              <forward><duration>4</duration></forward>
              <backup><duration>4</duration></backup>
              ${note("C", 3, 4, voice = "2", staff = 2)}
            </measure>
            <measure number="2">
              ${note("D", 5, 4, staff = 1)}
              <backup><duration>4</duration></backup>
              ${note("D", 3, 4, voice = "2", staff = 2)}
            </measure>
            """,
        )
        // Bar 1 is only silent for the top staff, not for the instrument.
        assertEquals(setOf<Int>(), ScorePlayback.restOnlyMeasures(score))
        val result = ScorePlayback.plan(score, 120, countIn = false, metronome = false, skipRests = true)
        assertEquals(listOf(0, 1), result.bars.map { it.first })
    }

    @Test fun `backing plays the other voices quieter and keeps their sounding pitches`() {
        val score = duet()
        val focused = PracticeVoice(part = 1, voice = "1")
        val plan = plan(score, focused, accompaniment = true, concert = false)
        assertEquals(listOf(58, 48, 62, 65), plan.tones.map { it.midi })
        assertEquals(listOf(0L, 0L, 500L, 1000L), plan.tones.map { it.startMs })
        assertEquals(1f, plan.tones.single { it.midi == 48 }.gain)
        assertTrue(plan.tones.filter { it.midi != 48 }.all { it.gain in 0f..<1f })
        assertTrue(ScoreSynth.render(plan, notes = false).all { it == 0.toShort() })
    }

    @Test fun `written pitch shifts the backing into the chosen instrument's key`() {
        val result = plan(duet(), accompaniment = true, concert = false)
        assertEquals(listOf(60, 50, 64, 67), result.tones.map { it.midi })
    }

    @Test fun `a chord shares its first note onset and a tie in one voice cannot extend the other`() {
        val score = score(
            """
            <measure number="1">$attributes
              ${note("C", 4, 4, tie = "start")}${note("E", 4, 4, chord = true)}
              <backup><duration>4</duration></backup>${note("C", 4, 4, voice = "2")}
            </measure>
            <measure number="2">
              ${note("C", 4, 4, tie = "stop")}
            </measure>
            """,
        )
        val result = plan(score, accompaniment = true).tones
        assertEquals(listOf(60 to 1000L, 64 to 500L, 60 to 500L), result.map { it.midi to it.durationMs })
        assertEquals(listOf(0L, 0L, 0L), result.map { it.startMs })
    }

    @Test fun `skip rests follows the selected voice even when accompaniment is enabled`() {
        val score = duet()
        val voice = PracticeVoice(part = 0, voice = "2")
        val result = ScorePlayback.plan(
            score, 120, countIn = false, metronome = false, skipRests = true, voice = voice, accompaniment = true,
        )
        assertEquals(listOf(0), result.bars.map { it.first })
        assertEquals(listOf(58, 48, 62), result.tones.map { it.midi })
    }

    @Test fun `an absent voice one defaults to a playable voice`() {
        val score = score("<measure number=\"1\">$attributes${note("C", 4, 4, voice = "2")}</measure>")
        assertEquals(listOf(ToneEvent(0, 500, 60)), plan(score).tones)
    }

    private fun duet() = score(
        """
        <measure number="1">
          $attributes
          <attributes><transpose><diatonic>-1</diatonic><chromatic>-2</chromatic></transpose></attributes>
          ${note("C", 4, 4)}
          <backup><duration>4</duration></backup>
          <forward><duration>4</duration><voice>2</voice></forward>
          ${note("E", 4, 4, voice = "2")}
        </measure>
        <measure number="2">${note("G", 4, 4)}</measure>
        """,
        "<measure number=\"1\">$attributes${note("C", 3, 8)}</measure>",
    )

    private fun plan(
        score: MusicXmlScore, voice: PracticeVoice? = null, accompaniment: Boolean = false, concert: Boolean = true,
    ) = ScorePlayback.plan(score, 120, concert, countIn = false, metronome = false, voice = voice, accompaniment = accompaniment)

    private fun grandStaff() = score(
        """
        <measure number="1">$attributes
          ${note("C", 5, 4, staff = 1)}
          <backup><duration>4</duration></backup>
          ${note("C", 3, 4, voice = "2", staff = 2)}
        </measure>
        """,
        firstName = "Piano",
    )

    private fun score(first: String, second: String = "", firstName: String = "Clarinet", group: Boolean = false) = MusicXmlScore.parse(
        """
        <score-partwise version="4.0">
          <part-list>
            ${if (group) "<part-group number='1' type='start'><group-symbol>bracket</group-symbol></part-group>" else ""}
            <score-part id="P1"><part-name>$firstName</part-name></score-part>
            <score-part id="P2"><part-name>Bassoon</part-name></score-part>
            ${if (group) "<part-group number='1' type='stop'/>" else ""}
          </part-list>
          <part id="P1">$first</part>
          ${if (second.isEmpty()) "" else "<part id=\"P2\">$second</part>"}
        </score-partwise>
        """.trimIndent(),
    )

    private fun note(
        step: String, octave: Int, duration: Int, voice: String = "1", chord: Boolean = false, tie: String? = null,
        staff: Int? = null,
    ) =
        "<note>${if (chord) "<chord/>" else ""}<pitch><step>$step</step><octave>$octave</octave></pitch>" +
            "<duration>$duration</duration>${if (tie != null) "<tie type=\"$tie\"/>" else ""}<voice>$voice</voice>" +
            "${if (staff != null) "<staff>$staff</staff>" else ""}</note>"

    private val attributes = "<attributes><divisions>4</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>"
}
