package app.stillwater.ui.midi

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.source.SourceId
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
        compose.setContent { StillwaterTheme(Palettes.default) { MidiScreen(SourceId.ThisDevice, "w", onBack = {}, onMessage = {}) } }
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
