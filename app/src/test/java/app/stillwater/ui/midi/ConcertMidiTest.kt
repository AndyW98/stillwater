package app.stillwater.ui.midi

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.concerts.ConcertRun
import app.stillwater.concerts.SetlistPiece
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.score.PcmStream
import app.stillwater.source.SourceId
import app.stillwater.synth.PlainTones
import app.stillwater.testing.MidiBytes
import app.stillwater.ui.concerts.ConcertSetlist
import app.stillwater.ui.score.LocalPcmOutput
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MIDI pieces of a concert (#103) with the real player over a silent audio output: what the pedal does, and what sounds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class ConcertMidiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    private class Output : PcmStream {
        var starts = 0
        var sounding = false
        override fun start(fill: (ShortArray) -> Boolean) { starts++; sounding = true }
        override fun stop() { sounding = false }
        override fun playedFrames() = 0L
    }

    private val outputs = ArrayList<Output>()
    private val messages = ArrayList<String>()
    private var run by mutableStateOf(ConcertRun(1, listOf(
        SetlistPiece("a", "Waltz", midi = true), SetlistPiece("b", "March", midi = true), SetlistPiece("c", "Broken", midi = true),
        SetlistPiece("d", "Finale", midi = true),
    )))
    private var ended = 0
    private var view: android.view.View? = null

    @Before fun setUp() {
        container.openInstrumentSounds = { PlainTones }
        mapOf("a" to MidiBytes.trio(), "b" to MidiBytes.waltz(), "c" to ByteArray(50), "d" to MidiBytes.trio()).forEach { (id, data) -> insert(id, data) }
    }

    private fun insert(id: String, data: ByteArray) = runBlocking {
        val path = "library/unsorted/$id.mid"
        container.storage.resolve(path).apply { parentFile?.mkdirs(); writeBytes(data) }
        container.db.localFiles().insert(
            LocalFileEntity(
                id = id, title = "File $id", titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.MANAGED,
                input = "", sourceUrl = null, location = path, folderId = null, sizeBytes = data.size.toLong(),
                mimeType = "audio/midi", thumbnailPath = null, addedAt = 0, status = IngestStatus.READY, progress = null,
                error = null, kind = FileKind.MIDI,
            ),
        )
    }

    private fun show() {
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalPcmOutput provides { Output().also { outputs += it } }) {
                StillwaterTheme(Palettes.default) {
                    Surface(Modifier.fillMaxSize()) {
                        key(run.current.fileId) {
                            MidiScreen(
                                SourceId.ThisDevice, run.current.fileId, onBack = {}, onMessage = { messages += it },
                                setlist = ConcertSetlist.of(run, { run = it }) { ended++ },
                            )
                        }
                    }
                }
            }
        }
        ready()
    }

    /** The piece on the stand is laid out and could be played. */
    private fun ready() {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("pianoRoll").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Bar 1 of", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) }; compose.waitForIdle() }
    private fun showsPause() = compose.onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty()
    private fun sounding() = outputs.any { it.sounding }

    private fun play() {
        compose.onNodeWithContentDescription("Play").performClick()
        compose.waitUntil(10_000) { showsPause() }
        assertTrue(sounding())
    }

    private fun summon() = compose.onNode(SemanticsMatcher("shows the controls") {
        it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Show controls"
    }).performSemanticsAction(SemanticsActions.OnClick)

    @Test fun `it opens silent, in Concert Mode, with only the roll and the play bar`() {
        show()
        compose.onNodeWithContentDescription("End concert").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        compose.onNodeWithContentDescription("Share").assertDoesNotExist()
        compose.onNodeWithContentDescription("Hide Flute in the piano roll").assertDoesNotExist()
        assertEquals("nothing sounds by itself", 0, outputs.sumOf { it.starts })
    }

    @Test fun `the pedal goes on to the next piece, which waits in silence`() {
        show()
        play()
        press(Key.PageDown)
        assertEquals("b", run.current.fileId)
        assertFalse("the piece left behind stops", sounding())
        ready()
        val starts = outputs.sumOf { it.starts }
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        press(Key.PageUp)
        assertEquals("back never leaves the piece", "b", run.current.fileId)
        assertEquals("the pedal never starts the music", starts, outputs.sumOf { it.starts })
    }

    @Test fun `space and enter are pedal keys too, also after a button was used`() {
        show()
        compose.onNodeWithContentDescription("Faster").performClick()
        compose.onNodeWithContentDescription("Faster").performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.Spacebar)
        assertEquals("b", run.current.fileId)
        assertEquals(0, outputs.sumOf { it.starts })
    }

    @Test fun `leaving while the sounds are still loading never starts them`() {
        val opened = java.util.concurrent.CountDownLatch(1)
        val asked = java.util.concurrent.CountDownLatch(1)
        container.openInstrumentSounds = { asked.countDown(); opened.await(); PlainTones }
        show()
        compose.onNodeWithContentDescription("Play").performClick()
        assertTrue(asked.await(10, java.util.concurrent.TimeUnit.SECONDS))
        press(Key.PageDown)
        assertEquals("b", run.current.fileId)
        opened.countDown()
        ready()
        assertFalse(showsPause())
        assertEquals(0, outputs.sumOf { it.starts })
        assertEquals(emptyList<String>(), messages)
    }

    @Test fun `a file that can't be read says so and the pedal still moves on`() {
        run = run.copy(index = 1)
        show()
        press(Key.PageDown)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("This isn't a MIDI file").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("End concert").assertIsDisplayed()
        press(Key.PageDown)
        assertEquals("d", run.current.fileId)
        ready()
        press(Key.PageDown)
        assertEquals("nothing after the last piece", "d", run.current.fileId)
        assertEquals(0, ended)
    }

    @Test fun `the summoned controls name the piece, move between pieces and end the concert`() {
        show()
        summon()
        compose.onNodeWithText("File a").assertIsDisplayed()
        compose.onNodeWithText("1 / 4 · Next: March").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next piece").performClick()
        ready()
        summon()
        compose.onNodeWithText("2 / 4 · Next: Broken").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous piece").performClick()
        assertEquals("a", run.current.fileId)
        ready()
        compose.onNodeWithContentDescription("End concert").performClick()
        assertEquals(1, ended)
    }

    @Test fun `any piece can be chosen from the list, and it opens silent`() {
        show()
        play()
        summon()
        compose.onNodeWithText("File a").performClick()
        compose.onNodeWithText("Finale").performClick()
        compose.waitForIdle()
        assertEquals("d", run.current.fileId)
        assertFalse(sounding())
        ready()
        assertFalse(showsPause())
    }

    @Test fun `back closes the controls first, then ends the concert`() {
        show()
        summon()
        compose.onNodeWithText("File a").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("File a").assertDoesNotExist()
        assertEquals(0, ended)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, ended)
    }

    @Test fun `the screen stays on when the music is paused and on the next piece`() {
        show()
        fun staysOn() = compose.runOnIdle { view!!.keepScreenOn }
        assertTrue(staysOn())
        play()
        assertTrue(staysOn())
        compose.onNodeWithContentDescription("Pause").performClick()
        assertTrue("a pause on stage mustn't let the screen go dark", staysOn())
        press(Key.PageDown)
        ready()
        assertTrue(staysOn())
    }

    @Test fun `speed, loop and place work on stage and start over with the next piece`() {
        show()
        compose.onNodeWithContentDescription("Slower").performClick()
        compose.onNodeWithText("90% · ♩ = 108").assertIsDisplayed()
        compose.onNodeWithText("Loop").performClick()
        compose.onNodeWithText("Loop bars").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next note").performClick()
        press(Key.PageDown)
        ready()
        compose.onNodeWithText("100% · ♩ = 120").assertIsDisplayed()
        compose.onNodeWithText("Loop bars").assertDoesNotExist()
        compose.onNodeWithText("Bar 1 of 16").assertIsDisplayed()
    }
}
