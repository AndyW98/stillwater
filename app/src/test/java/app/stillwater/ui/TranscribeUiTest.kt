package app.stillwater.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import app.stillwater.StillwaterApp
import app.stillwater.ai.models.UseCase
import app.stillwater.ai.speech.TranscriptionScheduler
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import app.stillwater.ui.transcription.TranscribeEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class TranscribeUiTest {
    @get:Rule val compose = createComposeRule()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container
    private val useCase = UseCase.TRANSCRIBE_RECORDINGS

    @After fun off() {
        container.transcription.cancel("rec1")
        container.aiSettings.setEnabled(false)
    }

    private fun entry() = compose.setContent { StillwaterTheme(Palettes.default) { TranscribeEntry("rec1") } }

    @Test fun `the entry is hidden with AI off and shown with AI on`() {
        container.aiSettings.setEnabled(false)
        entry()
        compose.onNodeWithText("Transcribe…").assertDoesNotExist()
        compose.runOnIdle { container.aiSettings.setEnabled(true) }
        compose.onNodeWithText("Transcribe…").assertExists()
    }

    @Test fun `with no model the sheet offers set-up`() {
        container.modelStore.delete(useCase)
        container.aiSettings.setEnabled(true)
        entry()
        compose.onNodeWithText("Transcribe…").performClick()
        compose.onNodeWithText("Set up (about 190 MB download)").assertIsEnabled().performClick()
        compose.runOnIdle {
            assert(container.modelStore.selected(useCase).value)
            container.modelStore.cancelSetup(useCase)
        }
    }

    @Test fun `with the model ready Start enqueues one job for the recording`() {
        val store = container.modelStore
        container.aiSettings.setEnabled(true)
        store.defaultFile(useCase).apply { parentFile!!.mkdirs(); writeText("lmgg") }
        store.finishSetup(useCase)
        try {
            entry()
            compose.onNodeWithText("Transcribe…").performClick()
            compose.onNodeWithText("Start").performClick()
            val wm = WorkManager.getInstance(ApplicationProvider.getApplicationContext<StillwaterApp>())
            assertEquals(1, wm.getWorkInfosByTag(TranscriptionScheduler.recordTag("rec1")).get().size)
        } finally {
            store.delete(useCase)
        }
    }
}
