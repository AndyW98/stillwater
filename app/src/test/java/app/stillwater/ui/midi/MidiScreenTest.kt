package app.stillwater.ui.midi

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class MidiScreenTest {
    @get:Rule val compose = createComposeRule()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    private val messages = ArrayList<String>()

    private fun show(data: ByteArray) {
        runBlocking {
            val path = "library/unsorted/w.mid"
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
