package app.stillwater.ui.reader

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.LinkedScore
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PcmPlayer
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.ScorePlayer
import app.stillwater.score.TrackingMode
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayAlongBarTest {
    @get:Rule val compose = createComposeRule()

    private val idle = mutableStateOf<Pair<Int, Double>?>(null)

    private class SilentAudio : PcmPlayer {
        var starts = 0
        override fun start(pcm: ShortArray, onDone: () -> Unit) { starts++ }
        override fun pause() {}
        override fun resume() {}
        override fun stop() {}
        override fun positionMs() = 0L
    }

    private fun session(audio: PcmPlayer): PlayAlongSession {
        val xml = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + (1..20).joinToString("") { "C D E F|" }).musicXml
        return PlayAlongSession(ScorePlayer(audio), LinkedScore("x", xml, MusicXmlScore.parse(xml), null))
    }

    @Test fun `tapping a bar on the strip chooses it, and play starts there`() {
        val audio = SilentAudio()
        val session = session(audio)
        val chosen = mutableListOf<Int>()
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                PlayAlongBar(
                    session, idle, TrackingMode.CURSOR, {},
                    onChoose = { chosen += it; session.select(it) }, onPlayPause = { session.playPause() }, onClose = {}, notice = "Followed by the bar.",
                )
            }
        }
        // Bar 17 of 20: 82.5% along the strip.
        compose.onNodeWithContentDescription("Measures", substring = true).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.825f, height / 2f)) }
        compose.waitForIdle()
        assertEquals(listOf(16), chosen)
        compose.onNodeWithContentDescription("Play from bar 17").performClick()
        assertEquals(1, audio.starts)
        assertEquals(16, session.start.value)
        compose.onNodeWithText("Followed by the bar.").assertExists()
    }

    @Test fun `dragging along the strip chooses where the drag ends`() {
        val session = session(SilentAudio())
        val chosen = mutableListOf<Int>()
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                PlayAlongBar(session, idle, TrackingMode.CURSOR, {}, onChoose = { chosen += it }, onPlayPause = {}, onClose = {}, notice = null)
            }
        }
        compose.onNodeWithContentDescription("Measures", substring = true).performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.6f) }
        compose.waitForIdle()
        assertEquals(1, chosen.size)
        assertTrue(chosen.single().toString(), chosen.single() in 10..12)
    }

    @Test fun `a subtle cursor and the original page are the defaults, and choices are remembered`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = PlayAlongPrefs(context, "a")
        assertEquals(TrackingMode.CURSOR, prefs.tracking.value)
        assertEquals(ScoreView.ORIGINAL, prefs.view.value)
        assertTrue(prefs.barShown.value)
        prefs.setTracking(TrackingMode.HIGHLIGHT)
        prefs.setView(ScoreView.MUSICXML)
        prefs.setBarShown(false)
        val again = PlayAlongPrefs(context, "a")
        assertEquals(TrackingMode.HIGHLIGHT, again.tracking.value)
        assertEquals(ScoreView.MUSICXML, again.view.value)
        assertEquals(false, again.barShown.value)
        // The view is per score; tracking is for all.
        assertEquals(ScoreView.ORIGINAL, PlayAlongPrefs(context, "b").view.value)
        assertEquals(TrackingMode.HIGHLIGHT, PlayAlongPrefs(context, "b").tracking.value)
        // A score never opens on its MIDI: that view isn't remembered, even if it was once stored.
        prefs.setView(ScoreView.MIDI)
        assertEquals(ScoreView.MUSICXML, PlayAlongPrefs(context, "a").view.value)
        context.getSharedPreferences("play_along", 0).edit().putString("view:c", "MIDI").commit()
        assertEquals(ScoreView.ORIGINAL, PlayAlongPrefs(context, "c").view.value)
    }

    @Test fun `the Loop chip loops from the start bar, the steppers move its ends, and a drag sets the range`() {
        val session = session(SilentAudio())
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                PlayAlongBar(session, idle, TrackingMode.CURSOR, {}, onChoose = { session.select(it) }, onPlayPause = {}, onClose = {}, notice = null)
            }
        }
        session.select(4)
        compose.onNodeWithText("Loop").performScrollTo().performClick()
        assertEquals(app.stillwater.score.LoopRange(4, 7), session.loop.value)
        compose.onNodeWithContentDescription("Loop end later").performClick()
        compose.onNodeWithContentDescription("Loop start earlier").performClick()
        assertEquals(app.stillwater.score.LoopRange(3, 8), session.loop.value)
        // With a loop on, a drag sets the loop instead of the start.
        compose.onNodeWithContentDescription("Measures: looping", substring = true).performTouchInput { swipeRight(startX = width * 0.5f, endX = width * 0.8f) }
        compose.waitForIdle()
        val loop = session.loop.value!!
        assertTrue(loop.toString(), loop.first in 10..11 && loop.last in 15..16)
        compose.onNodeWithContentDescription("Stop looping").performClick()
        assertEquals(null, session.loop.value)
    }

    @Test fun `the tempo can change while playing and the audio restarts from the same place`() {
        val audio = SilentAudio()
        val session = session(audio)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                PlayAlongBar(session, idle, TrackingMode.CURSOR, {}, onChoose = {}, onPlayPause = { session.playPause() }, onClose = {}, notice = null)
            }
        }
        compose.onNodeWithContentDescription("Play from bar 1").performClick()
        val before = session.settings.value.tempo
        compose.onNodeWithContentDescription("Faster").performClick()
        assertEquals(before + 4, session.settings.value.tempo)
        assertEquals(2, audio.starts)
        compose.onNodeWithText("Metronome").performScrollTo().performClick()
        assertTrue(session.settings.value.metronome)
        assertEquals(3, audio.starts)
    }
}
