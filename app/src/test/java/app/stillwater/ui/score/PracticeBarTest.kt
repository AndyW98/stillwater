package app.stillwater.ui.score

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.LinkedScore
import app.stillwater.score.LoopRange
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PcmPlayer
import app.stillwater.score.PlayAlongSession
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
