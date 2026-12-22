package app.stillwater.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.LinkedScore
import app.stillwater.score.MapLine
import app.stillwater.score.MapMeasure
import app.stillwater.score.MapPage
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PcmStream
import app.stillwater.score.PlayAlong
import app.stillwater.score.ScoreMap
import app.stillwater.score.ScoreSynth
import app.stillwater.score.Tracking
import app.stillwater.source.OpenTarget
import app.stillwater.ui.score.LocalPcmOutput
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The whole reader turning pages while the real player plays, over an audio output the test moves on bar by bar (#60). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp")
@OptIn(ExperimentalTestApi::class)
class AutoTurnReaderTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private class Output : PcmStream {
        private var fill: ((ShortArray) -> Boolean)? = null
        private var played = 0L
        override fun start(fill: (ShortArray) -> Boolean) { this.fill = fill; played = 0 }
        override fun stop() { fill = null }
        override fun playedFrames() = played
        fun play(frames: Int) { fill?.invoke(ShortArray(frames)); played += frames }
    }

    private val output = Output()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before @After fun reset() {
        context.getSharedPreferences("play_along", Context.MODE_PRIVATE).edit().clear().commit()
        ReaderLayoutPrefs(context, "").setMode(ReadingMode.SCROLL)
    }

    /** Three pages of four bars; 4/4 at the default 100, so a bar lasts 2.4 seconds. */
    private fun show(mode: ReadingMode, lead: Int) {
        PlayAlongPrefs(context, "").setTurnLead(lead)
        ReaderLayoutPrefs(context, "").setMode(mode)
        val xml = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + (1..12).joinToString("") { "C D E F|" }).musicXml
        val score = MusicXmlScore.parse(xml)
        val line = MapLine(0, 1000, 200.0, 0.0, 0.0, 10.0)
        val map = ScoreMap(
            pages = List(3) { MapPage(it, 1000, 1400, listOf(line)) },
            measures = List(12) { MapMeasure(it / 4, 0, Tracking.MEASURE, (it % 4) * 250.0, (it % 4 + 1) * 250.0, shape = "") },
        )
        val f = tmp.newFile("score.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val pages = object : PdfPages {
            override fun open(fd: ParcelFileDescriptor) = object : PdfDoc {
                override val pageCount = 3
                override fun renderPage(index: Int, maxEdge: Int): Bitmap = Bitmap.createBitmap(maxEdge * 5 / 7, maxEdge, Bitmap.Config.ARGB_8888)
                override fun close() = fd.close()
            }
        }
        val vm = PdfReaderViewModel<String>(OpenTarget.Pdf(Uri.fromFile(f).toString(), "Etude", 0, false), pages, onPage = {})
        compose.setContent {
            CompositionLocalProvider(LocalPcmOutput provides { output }) {
                StillwaterTheme(Palettes.default) {
                    Box(Modifier.fillMaxSize()) {
                        ReaderContent(vm, "Etude", null, onBack = {}, linkedScore = LinkedScore("x", xml, score, PlayAlong(map, score)))
                    }
                }
            }
        }
        compose.waitUntil(30_000) { compose.onAllNodesWithText("Page 1 of 3").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        // The cursor asks for every frame while playing, so from here the clock is moved by hand.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Play from bar 1").performClick()
        settle()
    }

    private fun settle() = repeat(3) { compose.mainClock.advanceTimeBy(100) }
    private fun bars(n: Int) = repeat(n) { output.play(ScoreSynth.SAMPLE_RATE * 12 / 5); settle() }
    private fun onPage(n: Int) = compose.onNodeWithText("Page $n of 3").assertExists()
    private fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) }; settle() }

    private fun turnsEarlyAndThePedalWins() {
        compose.onNodeWithText("Turns to page 2 at bar 4").assertExists()
        bars(2)
        onPage(1)
        bars(1) // bar 4 starts
        onPage(2)
        compose.onNodeWithText("Turns ", substring = true).assertExists()
        press(Key.PageUp)
        onPage(1)
        compose.onNodeWithText("Turns to page 2 when the music gets there").assertExists()
        bars(1)
        onPage(2)
        press(Key.PageUp)
        onPage(1)
        compose.onNodeWithText("Paused: you turned the page").assertExists()
        bars(1)
        onPage(1)
        compose.onNodeWithText("Follow the music").performClick()
        settle()
        onPage(2)
        compose.onNodeWithText("Auto-turn").performClick()
        settle()
        bars(4)
        onPage(2)
        compose.onNodeWithText("Pages stay until you turn them").assertExists()
    }

    @Test fun `scrolling turns a bar early, and the pedal and the switch win`() {
        show(ReadingMode.SCROLL, lead = 1)
        turnsEarlyAndThePedalWins()
    }

    @Test fun `with nothing changed, pages turn when the music gets there and the play bar stays as it was`() {
        show(ReadingMode.SCROLL, lead = 0)
        compose.onNodeWithText("Auto-turn").assertDoesNotExist()
        bars(3)
        onPage(1)
        bars(1)
        onPage(2)
        bars(4)
        onPage(3)
    }

    @Test fun `half pages keep up with the music, and a hand turn away pauses them`() {
        show(ReadingMode.HALF_PAGE, lead = 0)
        // Page 2's top comes in with the pedal, then its music.
        press(Key.PageDown)
        bars(4)
        press(Key.PageDown)
        press(Key.PageDown)
        press(Key.PageDown)
        onPage(3)
        compose.onNodeWithText("Paused: you turned the page").assertExists()
        bars(4)
        compose.onNodeWithText("Paused: you turned the page").assertDoesNotExist()
        onPage(3)
    }

    @Config(qualifiers = "w412dp-h900dp")
    @Test fun `on a phone the options stay in reach while playing`() {
        show(ReadingMode.SCROLL, lead = 0)
        compose.onNodeWithContentDescription("Play-along options").assertIsDisplayed().performClick()
        settle()
        compose.onNodeWithText("Automatic page turns\u2026").performClick()
        settle()
        compose.onNodeWithText("Turn pages with the music").performClick()
        settle()
        bars(5)
        onPage(1)
    }
}
