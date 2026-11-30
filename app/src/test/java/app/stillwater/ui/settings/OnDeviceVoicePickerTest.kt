package app.stillwater.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.ai.models.ModelState
import app.stillwater.ai.speech.voiceChoices
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class OnDeviceVoicePickerTest {
    @get:Rule val compose = createComposeRule()

    private fun show(
        state: ModelState,
        voice: String = "am_michael",
        voices: List<String> = listOf("am_michael", "af_bella"),
        speak: suspend (String, String, () -> Unit) -> Unit = { _, _, _ -> },
        onSetUp: () -> Unit = {},
    ) = compose.setContent {
        StillwaterTheme(Palettes.default) {
            OnDeviceVoicePicker(voice, true, state, { voices }, speak, onSetUp, {}, {})
        }
    }

    @Test fun `before set up the button offers Set up instead of Test and shows the chosen voice by name`() {
        var setUp = 0
        show(ModelState.Missing, onSetUp = { setUp++ })
        compose.onNodeWithText("Voice · Michael · American English, male").assertExists()
        compose.onNodeWithText("Test").assertDoesNotExist()
        compose.onNodeWithText("Set up Read aloud").performClick()
        assertEquals(1, setUp)
    }

    @Test fun `the drop-down rows show readable names for the known list and the model's own list`() {
        compose.setContent { StillwaterTheme(Palettes.default) { Column { VoiceMenuItems(voiceChoices(null)) {} } } }
        compose.onNodeWithText("Michael · American English, male").assertExists()
        compose.onNodeWithText("Emma · British English, female").assertExists()
        compose.onNodeWithText("af_heart").assertDoesNotExist()
    }

    @Test fun `picking a row reports its voice id`() {
        var picked: String? = null
        compose.setContent {
            StillwaterTheme(Palettes.default) { Column { VoiceMenuItems(voiceChoices(listOf("am_michael", "af_bella"))) { picked = it } } }
        }
        compose.onNodeWithText("Emma · British English, female").assertDoesNotExist()
        compose.onNodeWithText("Bella · American English, female").performClick()
        assertEquals("af_bella", picked)
    }

    @Test fun `Test speaks the sample with the selected voice, shows loading then speaking, and cancel stops it`() {
        val spoken = mutableListOf<Pair<String, String>>()
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        show(ModelState.Ready(java.io.File("m.gguf"), false), speak = { text, voice, onPlaying ->
            spoken += text to voice
            try {
                gate.await() // the model is loading
                onPlaying()
                CompletableDeferred<Unit>().await() // speaking until cancelled
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled = true
                throw e
            }
        })
        compose.onNodeWithText("Test").performClick()
        compose.onNodeWithText("Loading…").assertExists()
        assertEquals(listOf("Hello, I'm Michael. This is how I sound." to "am_michael"), spoken)
        compose.runOnIdle { gate.complete(Unit) }
        compose.onNodeWithText("Speaking…").assertExists()
        compose.onNodeWithText("Speaking…").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Test").assertExists()
        assertEquals(true, cancelled)
    }
}
