package app.stillwater.ui.midi

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.conversions.ConversionKind
import app.stillwater.conversions.ConversionState
import app.stillwater.ui.score.ScoreTopBar
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What "Convert to MIDI" (#97) shows while it works, when it's ready and when it fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MidiExportDialogTest {
    @get:Rule val compose = createComposeRule()

    private fun job(state: ConversionState, file: String? = null, message: String? = null, warnings: String? = null) = ConversionJobEntity(
        id = "job", batchId = "b", kind = ConversionKind.MIDI, sourceId = "score", sourceTitle = "Sonata", requestKey = "k",
        connectionId = null, connectionFingerprint = null, startPage = 0, pageCount = 1, state = state, resultFileId = file,
        message = message, warnings = warnings, createdAt = 0,
    )

    @Test fun `the state follows the queue's job`() {
        assertEquals(MidiExportState.Working, midiExportState(null, null))
        assertEquals(MidiExportState.Working, midiExportState(null, job(ConversionState.QUEUED)))
        assertEquals(MidiExportState.Working, midiExportState(null, job(ConversionState.RUNNING)))
        assertEquals(
            MidiExportState.Ready("f", 0, listOf("one", "two")),
            midiExportState(null, job(ConversionState.COMPLETED, file = "f", warnings = "one\ntwo")),
        )
        assertEquals(MidiExportState.Failed("No notes"), midiExportState(null, job(ConversionState.FAILED, message = "No notes")))
        assertEquals(MidiExportState.Failed("Unreadable"), midiExportState("Unreadable", null))
    }

    @Test fun `a ready export names its limits and can be played, saved, shared and opened`() {
        val calls = mutableListOf<String>()
        val state = mutableStateOf<MidiExportState>(MidiExportState.Working)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                MidiExportDialog(
                    state.value, playing = false, unsavedEdits = true, transposed = true, problem = null, saved = true,
                    onPlay = { calls += "play $it" }, onShare = { calls += "share $it" }, onOpenWith = { calls += "open $it" },
                    onSaveCopy = { calls += "save $it" },
                    onRetry = { calls += "retry" }, onDismiss = { calls += "close" },
                )
            }
        }
        compose.onNodeWithText("at no cost", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Share…").assertDoesNotExist()

        state.value = MidiExportState.Ready("f", 12, listOf("2 grace notes were left out."))
        compose.onNodeWithText("12 measures", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2 grace notes", substring = true).assertIsDisplayed()
        compose.onNodeWithText("unsaved edits", substring = true).assertIsDisplayed()
        compose.onNodeWithText("playback transposition", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Saved a copy.").assertIsDisplayed()
        compose.onNodeWithText("Save a copy…").performClick()
        compose.onNodeWithText("Share…").performClick()
        compose.onNodeWithText("Open with…").performClick()

        state.value = MidiExportState.Failed("There are no notes to export in this score.")
        compose.onNodeWithText("no notes to export", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("play f", "save f", "share f", "open f", "retry", "close"), calls)
    }

    @Test fun `a score with no MusicXML explains the cost before leading to the conversion`() {
        var converts = 0
        compose.setContent { StillwaterTheme(Palettes.default) { MidiNeedsMusicXmlDialog(onConvert = { converts++ }, onDismiss = {}) } }
        compose.onNodeWithText("may charge", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Convert to MusicXML…").performClick()
        assertEquals(1, converts)
    }

    @Test fun `the score screen offers it once the score is loaded`() {
        val loaded = mutableStateOf(false)
        var opened = 0
        compose.setContent { ScoreTopBar("Part", loaded.value, false, {}, {}, {}, {}, onMidi = { opened++ }) }
        compose.onNodeWithContentDescription("Convert to MIDI").assertDoesNotExist()
        loaded.value = true
        compose.onNodeWithContentDescription("Convert to MIDI").performClick()
        assertEquals(1, opened)
    }
}
