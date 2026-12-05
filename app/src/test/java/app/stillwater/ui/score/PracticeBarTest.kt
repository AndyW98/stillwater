package app.stillwater.ui.score

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.LinkedScore
import app.stillwater.score.LoopRange
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PcmPlayer
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.PracticeVoice
import app.stillwater.score.ScorePlayer
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The score screen's practice controls over the shared session (#76). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PracticeBarTest {
    @get:Rule val compose = createComposeRule()

    private class Audio : PcmPlayer {
        var starts = 0
        override fun start(pcm: ShortArray, onDone: () -> Unit) { starts++ }
        override fun pause() {}
        override fun resume() {}
        override fun stop() {}
        override fun positionMs() = 0L
    }

    private fun session(abc: String, audio: Audio = Audio()): PlayAlongSession {
        val xml = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n$abc").musicXml
        return PlayAlongSession(ScorePlayer(audio), LinkedScore("x", xml, MusicXmlScore.parse(xml), null))
    }

    private fun show(session: PlayAlongSession, startBar: Int? = null) = compose.setContent {
        StillwaterTheme(Palettes.default) { PracticeBar(session, startBar, {}, { session.playPause() }) }
    }

    @Test fun `the loop chip loops from the tapped bar, the steppers move the ends and closing ends the loop`() {
        val s = session((1..12).joinToString("") { "C D E F|" })
        show(s, startBar = 5)
        compose.onNodeWithText("Loop").performClick()
        assertEquals(LoopRange(4, 7), s.loop.value)
        compose.onNodeWithContentDescription("Loop end later").performClick()
        compose.onNodeWithContentDescription("Loop start later").performClick()
        assertEquals(LoopRange(5, 8), s.loop.value)
        compose.onNodeWithText("Count-in each time").performClick()
        assertTrue(s.settings.value.loopCountIn)
        compose.onNodeWithContentDescription("Stop looping").performClick()
        assertEquals(null, s.loop.value)
    }

    @Test fun `skip rests and repeats chips show only when the score has rest bars or repeats`() {
        show(session("C D E F|C D E F|"))
        compose.onNodeWithText("Skip rests").assertDoesNotExist()
        compose.onNodeWithText("Repeats").assertDoesNotExist()
    }

    @Test fun `choose a part and turn on accompaniment before playing`() {
        val xml = """
            <score-partwise>
              <part-list>
                <score-part id="P1"><part-name>Clarinet</part-name></score-part>
                <score-part id="P2"><part-name>Bassoon</part-name></score-part>
              </part-list>
              <part id="P1"><measure number="1">
                <note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration></note>
              </measure></part>
              <part id="P2"><measure number="1">
                <note><pitch><step>G</step><octave>3</octave></pitch><duration>4</duration></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val s = PlayAlongSession(ScorePlayer(Audio()), LinkedScore("duet", xml, MusicXmlScore.parse(xml), null))
        show(s)

        compose.onNodeWithText("Clarinet").performClick()
        compose.onNodeWithText("Bassoon").performClick()
        assertEquals(PracticeVoice(1, "1"), s.settings.value.voice)
        compose.onNodeWithText("Bassoon").performClick()
        compose.onNodeWithText("Accompaniment").performClick()
        assertTrue(s.settings.value.accompaniment)
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithText("Bassoon").assertIsNotEnabled()
    }

    @Test fun `a piano shows both staves as active and lets the player choose the lower staff`() {
        val xml = """
            <score-partwise>
              <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
              <part id="P1"><measure number="1">
                <attributes><staves>2</staves></attributes>
                <note><pitch><step>C</step><octave>5</octave></pitch><duration>4</duration><staff>1</staff></note>
                <backup><duration>4</duration></backup>
                <note><pitch><step>C</step><octave>3</octave></pitch><duration>4</duration><staff>2</staff></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val s = PlayAlongSession(ScorePlayer(Audio()), LinkedScore("piano", xml, MusicXmlScore.parse(xml), null))
        show(s)

        compose.onNodeWithText("Both staves").performClick()
        compose.onNodeWithText("Piano · Staff 2").performClick()
        assertEquals(PracticeVoice(0, "1", staff = 2), s.settings.value.voice)
        compose.onNodeWithText("Piano · Staff 2").assertExists()
    }

    @Test fun `a typed tempo is committed with Done, the steppers carry on from it, and a bad one is explained and ignored`() {
        val s = session("C D E F|C D E F|")
        show(s)
        compose.onNodeWithContentDescription("Tap to type a tempo", substring = true).performClick()
        compose.onNodeWithContentDescription("Tempo in beats per minute").performTextReplacement("72")
        compose.onNodeWithContentDescription("Tempo in beats per minute").performImeAction()
        assertEquals(72, s.settings.value.tempo)
        compose.onNodeWithText("♩ = 72").assertExists()
        compose.onNodeWithContentDescription("Faster").performClick()
        assertEquals(76, s.settings.value.tempo)
        compose.onNodeWithContentDescription("Tap to type a tempo", substring = true).performClick()
        compose.onNodeWithContentDescription("Tempo in beats per minute").performTextReplacement("fast")
        compose.onNodeWithContentDescription("Tempo in beats per minute").performImeAction()
        assertEquals(76, s.settings.value.tempo)
        compose.onNodeWithText("isn't a tempo", substring = true).assertExists()
        compose.onNodeWithContentDescription("Tap to type a tempo", substring = true).performClick()
        compose.onNodeWithContentDescription("Tempo in beats per minute").performTextReplacement("300")
        compose.onNodeWithContentDescription("Tempo in beats per minute").performImeAction()
        assertEquals(208, s.settings.value.tempo)
        compose.onNodeWithText("The fastest tempo is 208", substring = true).assertExists()
    }

    @Test fun `the tempo changes while playing`() {
        val audio = Audio()
        val s = session("C D E F|C D E F|", audio)
        show(s)
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithContentDescription("Slower").performClick()
        assertEquals(96, s.settings.value.tempo)
        assertEquals(2, audio.starts)
    }

}
