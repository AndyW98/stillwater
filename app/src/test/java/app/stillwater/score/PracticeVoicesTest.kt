package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeVoicesTest {
    @Test fun `the default is the first part and a second voice can be practised on its own`() {
        val score = duet()
        val voices = score.practiceScore().choices
        assertEquals(listOf("Clarinet · Voice 1", "Clarinet · Voice 2", "Bassoon"), voices.map { it.label })

        assertEquals(listOf(ToneEvent(0, 500, 58), ToneEvent(1000, 500, 65)), plan(score).tones)
        val secondVoice = PracticeVoice(part = 0, voice = "2")
        assertEquals(listOf(ToneEvent(500, 500, 62)), plan(score, secondVoice).tones)
        assertEquals(listOf(ToneEvent(500, 500, 64)), plan(score, secondVoice, concert = false).tones)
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

    private fun score(first: String, second: String = "") = MusicXmlScore.parse(
        """
        <score-partwise version="4.0">
          <part-list>
            <score-part id="P1"><part-name>Clarinet</part-name></score-part>
            <score-part id="P2"><part-name>Bassoon</part-name></score-part>
          </part-list>
          <part id="P1">$first</part>
          ${if (second.isEmpty()) "" else "<part id=\"P2\">$second</part>"}
        </score-partwise>
        """.trimIndent(),
    )

    private fun note(step: String, octave: Int, duration: Int, voice: String = "1", chord: Boolean = false, tie: String? = null) =
        "<note>${if (chord) "<chord/>" else ""}<pitch><step>$step</step><octave>$octave</octave></pitch>" +
            "<duration>$duration</duration>${if (tie != null) "<tie type=\"$tie\"/>" else ""}<voice>$voice</voice></note>"

    private val attributes = "<attributes><divisions>4</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>"
}
