package app.stillwater.ui.reader

import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.IngestRequest
import app.stillwater.midi.MidiExports
import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.PcmStream
import app.stillwater.score.ScoreSynth
import app.stillwater.ui.score.LocalPcmOutput
import androidx.compose.runtime.CompositionLocalProvider
import app.stillwater.score.LinkedScore
import app.stillwater.score.Tracking
import app.stillwater.score.ScoreMap
import app.stillwater.score.PlayAlong
import app.stillwater.score.MapPage
import app.stillwater.score.MapMeasure
import app.stillwater.score.MapLine
import app.stillwater.score.LoopRange
import app.stillwater.score.MusicXml
import app.stillwater.score.MusicXmlScore
import app.stillwater.synth.PlainTones
import app.stillwater.ui.midi.MIDI_PLACE_UNKNOWN
import app.stillwater.ui.midi.ScoreMidiBar
import app.stillwater.ui.midi.ScoreMidiPane
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A score's views and their one playhead (#102), through the real export queue: the MIDI takes the place over and gives it back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w800dp-h1200dp-mdpi")
class ScoreViewsTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<StillwaterApp>()
    private val container get() = app.container
    private lateinit var views: ScoreViews

    /** Plays only what the test asks for: Robolectric's own audio track gets through a whole piece in no time. */
    private class Output : PcmStream {
        @Volatile private var fill: ((ShortArray) -> Boolean)? = null
        @Volatile private var played = 0L
        override fun start(fill: (ShortArray) -> Boolean) { played = 0; this.fill = fill }
        override fun stop() { fill = null }
        override fun playedFrames() = played
        fun play(frames: Int) { fill?.invoke(ShortArray(frames)); played += frames }
    }
    private val output = Output()

    /** Eight bars of four quarters, 2.4 seconds each at the default 100 to the minute. */
    private val xml = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + "C D E F|".repeat(8)).musicXml

    @Before fun setUp() {
        container.openInstrumentSounds = { PlainTones }
        container.conversions.start(container.appScope)
    }

    private suspend fun store(text: String): String {
        val file = File(app.cacheDir, "s.musicxml").apply { writeText(text) }
        val id = container.pipeline.submit(IngestRequest.File(Uri.fromFile(file).toString(), true, title = "Gavotte", expectedKind = FileKind.OTHER))
        val dao = container.db.localFiles()
        val row = checkNotNull(dao.get(id)).file
        dao.delete(id)
        dao.insert(row.copy(location = Uri.fromFile(file).toString(), mimeType = MusicXml.MIME, status = IngestStatus.READY))
        return id
    }

    private fun show(stored: String = xml, map: ScoreMap? = null): String {
        val id = runBlocking { store(stored) }
        val score = MusicXmlScore.parse(xml)
        val linked = LinkedScore(id, xml, score, map?.let { PlayAlong(it, score) })
        val prefs = PlayAlongPrefs(app, "views")
        compose.setContent {
            CompositionLocalProvider(LocalPcmOutput provides { output }) {
                StillwaterTheme(Palettes.default) {
                    views = rememberScoreViews(linked, prefs) {}
                    Column {
                        ScoreViewChooser(views.view, views.choose)
                        Text("place ${views.playAlong?.position?.value}")
                        views.midi?.let { ScoreMidiBar(it, views.closeMidi); if (views.view == ScoreView.MIDI) ScoreMidiPane(it) }
                    }
                }
            }
        }
        return id
    }

    /** The main looper only runs what is waiting for it when asked to. */
    private fun awaiting(condition: () -> Boolean) = compose.waitUntil(20_000) { compose.waitForIdle(); condition() }

    private fun openMidi() {
        compose.onNodeWithText("MIDI").performClick()
        awaiting { views.midi?.follower?.playback?.piece != null }
        compose.waitForIdle()
    }

    @Test fun `the MIDI is made when it is chosen, belongs to the score and starts where the score was`() {
        val id = show()
        compose.onNodeWithText("Page").assertIsSelected()
        assertEquals("nothing is made before it is asked for", emptyList<String>(), runBlocking { container.versionDao.linkedFrom(id, MidiExports.RELATION) })
        compose.runOnIdle { views.playAlong!!.choosePosition(4, 0.25) }
        openMidi()
        assertEquals(1, runBlocking { container.versionDao.linkedFrom(id, MidiExports.RELATION) }.size)
        compose.onNodeWithText("place (4, 0.25)").assertExists()
        compose.onNodeWithText("The score's MIDI").assertExists()
        assertEquals(10_200_000L, views.midi!!.follower!!.playback.player.positionMicros())
    }

    @Test fun `every view follows the MIDI's place, a tap moves it, and leaving hands it back`() {
        show()
        openMidi()
        compose.runOnIdle { views.midi!!.follower!!.playback.seek(5_400_000) }
        compose.onNodeWithText("place (2, 0.25)").assertExists()
        compose.runOnIdle { assertEquals("the MusicXML highlights the note", 2 to 0.25, views.playAlong!!.highlighted(0)) }
        compose.runOnIdle { views.playAlong!!.choosePosition(6, 0.5) }
        compose.onNodeWithText("place (6, 0.5)").assertExists()
        compose.runOnIdle { assertEquals("the practice playback keeps still", 0, views.playAlong!!.session.start.value) }

        compose.onNodeWithText("MusicXML").performClick()
        compose.waitForIdle()
        assertNull("it wasn't playing, so it closed", views.midi)
        compose.runOnIdle { assertEquals("practising goes on from there", 6 to 0.5, views.playAlong!!.place()) }
    }

    @Test fun `pages turn with the MIDI, in the order and loop it plays`() {
        val line = MapLine(0, 1000, 200.0, 0.0, 0.0, 10.0)
        show(map = ScoreMap(
            pages = List(2) { MapPage(it, 1000, 1400, listOf(line)) },
            measures = List(8) { MapMeasure(it / 4, 0, Tracking.MEASURE, (it % 4) * 250.0, (it % 4 + 1) * 250.0, shape = "") },
        ))
        openMidi()
        val view = { views.playAlong!! }
        compose.runOnIdle { assertNull("opening the MIDI turns nothing", view().follow.value) }
        compose.runOnIdle { views.midi!!.follower!!.playback.seek(12_000_000) }
        compose.runOnIdle {
            assertEquals("moved while paused: its page is shown", 1 to true, view().follow.value!!.let { it.page to it.jump })
            assertNull(view().autoTurn.order)
            views.midi!!.follower!!.playback.changeLoop(LoopRange(4, 5))
        }
        compose.mainClock.autoAdvance = false
        fun until(condition: () -> Boolean) = compose.waitUntil(20_000) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
        compose.onNodeWithContentDescription("Play").performClick()
        until { view().autoTurn.order != null }
        val order = view().autoTurn.order!!
        assertEquals(listOf(0, 1, 2, 3, 4, 5) to 4, order.bars to order.loopTo)
        compose.onNodeWithContentDescription("Pause").performClick()
        until { view().autoTurn.order == null }
        compose.mainClock.autoAdvance = true
    }

    @Test fun `while it plays the other views follow it, until it is closed`() {
        show()
        openMidi()
        // The cursor asks for every frame while it plays, so the screen is never idle: step the clock by hand.
        compose.mainClock.autoAdvance = false
        fun until(condition: () -> Boolean) = compose.waitUntil(20_000) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
        compose.onNodeWithContentDescription("Play").performClick()
        until { views.midi?.playing == true }
        compose.onNodeWithText("Page").performClick()
        until { views.view == ScoreView.ORIGINAL }
        assertEquals("it plays on behind the page", true, views.midi?.playing)
        output.play(ScoreSynth.SAMPLE_RATE * 3) // five beats of the 100 a minute
        until { views.playAlong!!.position.value?.first == 1 }
        compose.onNodeWithContentDescription("Close the MIDI player").performClick()
        until { views.midi == null }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNull(views.midi)
        assertEquals(ScoreView.ORIGINAL, views.view)
    }

    @Test fun `without a certain match it plays but claims no place`() {
        // The library holds a newer text than the views show.
        show(stored = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + "C D E G|".repeat(8)).musicXml)
        openMidi()
        compose.onNodeWithText(MIDI_PLACE_UNKNOWN).assertExists()
        compose.onNodeWithContentDescription("Play").assertExists()
        compose.runOnIdle { views.midi!!.follower!!.playback.seek(5_400_000) }
        compose.onNodeWithText("place null").assertExists()
        compose.runOnIdle { assertNull("no wrong highlight either", views.playAlong!!.highlighted(0)) }
    }

    @Test fun `a score with nothing to play says so and can be tried again`() {
        show(stored = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + "z4|".repeat(2)).musicXml)
        compose.onNodeWithText("MIDI").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Try again").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("There are no notes to export in this score.").assertExists()
        compose.onNodeWithText("Page").performClick()
        compose.waitForIdle()
        assertNull(views.midi)
    }
}
