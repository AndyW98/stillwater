package app.stillwater.ui.midi

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.source.SourceId
import app.stillwater.synth.PlainTones
import app.stillwater.synth.SoundFontException
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.track
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class MidiScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    private val messages = ArrayList<String>()

    @Before fun setUp() {
        // FileProvider caches its roots statically; each Robolectric test has a new files dir, so start fresh.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            .let { (it.get(null) as java.util.HashMap<*, *>).clear() }
    }

    private fun show(data: ByteArray, extension: String = "mid") {
        runBlocking {
            val path = "library/unsorted/w.$extension"
            container.storage.resolve(path).apply { parentFile?.mkdirs(); writeBytes(data) }
            container.db.localFiles().insert(
                LocalFileEntity(
                    id = "w", title = "Waltz", titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.MANAGED,
                    input = "", sourceUrl = null, location = path, folderId = null, sizeBytes = data.size.toLong(),
                    mimeType = "audio/midi", thumbnailPath = null, addedAt = 0, status = IngestStatus.READY, progress = null,
                    error = null, kind = FileKind.MIDI,
                ),
            )
        }
        compose.setContent { StillwaterTheme(Palettes.default) { MidiScreen(SourceId.ThisDevice, "w", onBack = {}, onMessage = { messages += it }) } }
    }

    private fun await(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test fun `shows tempo, meter, key, length and every track`() {
        show(MidiBytes.trio())
        await("0:04")
        await("120 bpm at the start, 1 change")
        await("3/4")
        await("D major")
        await("Flute")
        await("Channel 1 · Flute · 2 notes · D5 to F♯5")
        await("Kit")
        await("Channel 10 · Drums · 2 notes")
        await("No notes")
    }

    @Test fun `a damaged file shows what was read and says so`() {
        show(MidiBytes.trio().let { it.copyOf(it.size - 12) })
        await("Track 3 is damaged; only its beginning could be read")
        await("Flute")
    }

    @Test fun `an unreadable file shows the reason instead of crashing`() {
        show(ByteArray(50))
        await("This isn't a MIDI file")
    }

    @Test fun `independent patterns are explained`() {
        show(MidiBytes.file(2, track { on(0, 60); off(480, 60) }, track { on(0, 60); off(4800, 60) }))
        await("This file holds 2 separate patterns, not one piece. Each has its own length and timing.")
        await("Channel 1 · 1 note · C4 · 0:05")
    }

    @Test fun `it plays, pauses, changes speed and loops`() {
        container.openInstrumentSounds = { PlainTones }
        show(MidiBytes.trio())
        await("0:00 / 0:04")
        await("100% · ♩ = 120")
        await("Bar 1 of 2")
        compose.onNodeWithContentDescription("Faster").performClick()
        await("110% · ♩ = 132")
        compose.onNodeWithText("110% · ♩ = 132").performClick()
        await("100% · ♩ = 120")

        compose.onNodeWithText("Loop").performClick()
        await("Loop bars")
        compose.onNodeWithContentDescription("Stop looping").performClick()
        compose.onNodeWithText("Loop bars").assertDoesNotExist()

        compose.onNodeWithContentDescription("Play").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test fun `sounds that can't be loaded are reported and it can be tried again`() {
        container.openInstrumentSounds = { throw SoundFontException("damaged") }
        show(MidiBytes.trio())
        await("0:00 / 0:04")
        compose.onNodeWithContentDescription("Play").performClick()
        compose.waitUntil(5_000) { messages.isNotEmpty() }
        assertEquals(listOf("Couldn't load the instrument sounds"), messages)
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test fun `each independent pattern can be played`() {
        show(MidiBytes.file(2, track { name("Verse"); on(0, 60); off(480, 60) }, track { name("Chorus"); on(0, 60); off(4800, 60) }))
        await("0:00 / 0:00")
        compose.onNode(hasText("Verse") and hasClickAction()).performClick()
        compose.onNode(hasText("Chorus") and hasClickAction()).performClick()
        await("0:00 / 0:05")
    }

    @Test fun `a file without notes has nothing to play`() {
        show(MidiBytes.file(0, track { name("Silence"); tempo(0, 500_000) }))
        await("Silence")
        compose.onNodeWithContentDescription("Play").assertDoesNotExist()
        compose.onNodeWithTag("pianoRoll").assertDoesNotExist()
    }

    // ---- piano roll (#100) ----

    private fun awaitRoll() = compose.waitUntil(5_000) { compose.onAllNodesWithTag("pianoRoll").fetchSemanticsNodes().isNotEmpty() }
    private fun roll() = compose.onNodeWithTag("pianoRoll")

    @Test fun `the piano roll names each note and starts playing from it`() {
        show(MidiBytes.trio())
        awaitRoll()
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Flute · D5 · bar 1 · 0:00.00, 1.50 s · velocity 80")
        repeat(3) { compose.onNodeWithContentDescription("Next note").performClick() }
        await("Flute · F♯5 · bar 2 · 0:01.50, 3.00 s · velocity 80")
        compose.onNodeWithContentDescription("Next note").assertIsNotEnabled()
        compose.onNodeWithText("Start here").performClick()
        await("0:01 / 0:04")
        await("Bar 2 of 2")
        compose.onNodeWithContentDescription("Previous note").performClick()
        await("Kit · Closed Hi-Hat · bar 1 · 0:00.25, 0.25 s · velocity 80")
    }

    @Test fun `tapping the roll moves there, and tapping a note picks it`() {
        show(MidiBytes.trio())
        awaitRoll()
        // Two seconds in, on the ruler: 4.5 seconds fill the width beside the 44 dp of keys.
        roll().performTouchInput { click(Offset(44.dp.toPx() + (width - 44.dp.toPx()) * 2.2f / 4.5f, 8.dp.toPx())) }
        await("0:02 / 0:04")
        compose.onNodeWithText("Start here").assertDoesNotExist()
        // The first flute note: D5 is six rows below the top, and 47 keys share the height.
        roll().performTouchInput {
            val row = ((height - 24.dp.toPx()) / 47).coerceIn(10.dp.toPx(), 22.dp.toPx())
            click(Offset(width * 0.2f, 24.dp.toPx() + 6.5f * row))
        }
        await("Flute · D5 · bar 1 · 0:00.00, 1.50 s · velocity 80")
        await("0:02 / 0:04")
    }

    @Test fun `a track can be hidden from the roll and shown again`() {
        show(MidiBytes.trio())
        awaitRoll()
        compose.onNodeWithContentDescription("Hide Flute in the piano roll").performClick()
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Kit · Bass Drum 1 · bar 1 · 0:00.00, 0.25 s · velocity 80")
        compose.onNodeWithContentDescription("Show Flute in the piano roll").performClick()
        compose.onNodeWithContentDescription("Previous note").performClick()
        await("Flute · D5 · bar 1 · 0:00.00, 1.50 s · velocity 80")
    }

    @Test fun `hiding the track of the selected note clears it`() {
        show(MidiBytes.trio())
        awaitRoll()
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Flute · D5 · bar 1 · 0:00.00, 1.50 s · velocity 80")
        compose.onNodeWithContentDescription("Hide Flute in the piano roll").performClick()
        compose.onAllNodesWithText("Start here").assertCountEquals(0)
    }

    @Test fun `zooming is offered as buttons and stops at its limits`() {
        show(MidiBytes.trio())
        awaitRoll()
        repeat(12) { if (compose.onAllNodes(hasContentDescription("Zoom in") and isEnabled()).fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithContentDescription("Zoom in").performClick() }
        compose.onNodeWithContentDescription("Zoom in").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Zoom out").performClick()
        compose.onNodeWithContentDescription("Zoom in").assertIsEnabled()
    }

    @Test fun `the roll says where it is for a screen reader`() {
        show(MidiBytes.trio())
        awaitRoll()
        roll().assertContentDescriptionEquals("Piano roll, 4 notes from C2 to F♯5")
        assertEquals("At 0:00 of 0:04", roll().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Config(sdk = [35], qualifiers = "w412dp-h900dp-port-xhdpi")
    @Test fun `a phone switches between the roll and the tracks`() {
        show(MidiBytes.trio())
        awaitRoll()
        compose.onNodeWithText("Flute").assertDoesNotExist()
        compose.onNodeWithText("Tracks").performClick()
        await("Flute")
        compose.onNodeWithText("Piano roll").performClick()
        awaitRoll()
    }

    @Test fun `each independent pattern has its own roll`() {
        show(MidiBytes.file(2, track { name("Verse"); on(0, 60); off(480, 60) }, track { name("Chorus"); on(0, 72); off(4800, 72) }))
        awaitRoll()
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Verse · C4 · bar 1 · 0:00.00, 0.50 s · velocity 80")
        compose.onNode(hasText("Verse") and hasClickAction()).performClick()
        compose.onNode(hasText("Chorus") and hasClickAction()).performClick()
        await("0:00 / 0:05")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Start here").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Chorus · C5 · bar 1 · 0:00.00, 5.00 s · velocity 80")
    }

    @Test fun `a file timed by the clock has a roll without bars`() {
        // 25 frames a second, 40 ticks a frame: a tick is a millisecond.
        show(MidiBytes.file(0, track { name("Cue"); on(0, 60); off(1500, 60) }, division = 0xE728))
        awaitRoll()
        compose.onNodeWithContentDescription("Next note").performClick()
        await("Cue · C4 · 0:00.00, 1.50 s · velocity 80")
    }

    /** Shortened messages, Latin-1 text and another program's chunk: writing it again would change its bytes. */
    private val awkward = MidiBytes.header(0, 1) + MidiBytes.chunk("XFIH", MidiBytes.bytes(1, 2, 3)) + MidiBytes.chunk("MTrk", track {
        meta(0, 3, "Fl\u00FBte".toByteArray(Charsets.ISO_8859_1)); raw(0, 0x90, 60, 80); raw(480, 60, 0)
    })

    private fun started(): Intent {
        var intent: Intent? = null
        compose.waitUntil(5_000) { shadowOf(compose.activity).nextStartedActivity?.also { intent = it } != null }
        return intent!!
    }

    private fun saveTo(output: OutputStream?): Intent {
        await("0:00 / 0:00")
        compose.onNodeWithContentDescription("Save a copy").performClick()
        val picker = started()
        val destination = Uri.parse("content://documents/1")
        if (output != null) shadowOf(compose.activity.contentResolver).registerOutputStream(destination, output)
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(picker, Activity.RESULT_OK, Intent().setData(destination)) }
        compose.waitUntil(5_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle() // the copy reports back from its own thread
            messages.isNotEmpty()
        }
        return picker
    }

    @Test fun `saving a copy keeps every byte and the file's name`() {
        show(awkward, "midi")
        val out = ByteArrayOutputStream()
        val picker = saveTo(out)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.action)
        assertEquals("audio/midi", picker.type)
        assertEquals("Waltz.midi", picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals(listOf("Saved a copy"), messages)
        assertArrayEquals(awkward, out.toByteArray())
        assertArrayEquals("the library's file is untouched", awkward, container.storage.resolve("library/unsorted/w.midi").readBytes())
    }

    @Test fun `a copy that can't be written says why`() {
        show(awkward)
        saveTo(object : OutputStream() {
            override fun write(b: Int) = throw IOException("disk full")
        })
        assertEquals(listOf("Couldn't save a copy: disk full"), messages)
    }

    @Suppress("DEPRECATION")
    @Test fun `sharing hands over the original under its title`() {
        show(awkward)
        await("0:00 / 0:00")
        compose.onNodeWithContentDescription("Share").performClick()
        val chooser = started()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("audio/midi", send.type)
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        val resolver = compose.activity.contentResolver
        assertArrayEquals(awkward, resolver.openInputStream(uri)!!.use { it.readBytes() })
        val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
        assertEquals("Waltz.mid", name)
    }

    @Test fun `labels read naturally`() {
        assertEquals("F minor", keyName(-4, true))
        assertEquals("C major", keyName(0, false))
        assertEquals("C♭ major", keyName(-7, false))
        assertEquals("A♯ minor", keyName(7, true))
        assertEquals("C4", noteName(60))
        assertEquals("C-1", noteName(0))
        assertEquals("G9", noteName(127))
    }
}
