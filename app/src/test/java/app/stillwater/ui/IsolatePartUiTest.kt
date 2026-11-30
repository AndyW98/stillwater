package app.stillwater.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.WorkInfo
import app.stillwater.StillwaterApp
import app.stillwater.ai.models.ModelState
import app.stillwater.isolation.PartIsolationScheduler
import app.stillwater.ui.isolation.IsolatePartEntry
import app.stillwater.ui.isolation.IsolatePartSheet
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class IsolatePartUiTest {
    @get:Rule val compose = createComposeRule()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    @After fun off() { container.aiSettings.setEnabled(false) }

    private fun entry() = compose.setContent {
        StillwaterTheme(Palettes.default) { IsolatePartEntry("rec1") }
    }

    @Test fun `the entry is hidden with AI off and shown with AI on`() {
        container.aiSettings.setEnabled(false)
        entry()
        compose.onNodeWithText("Isolate a part…").assertDoesNotExist()
        compose.runOnIdle { container.aiSettings.setEnabled(true) }
        compose.onNodeWithText("Isolate a part…").assertExists()
    }

    @Test fun `with no model the button is Set up and calls setUp`() {
        container.aiSettings.setEnabled(true)
        entry()
        compose.onNodeWithText("Isolate a part…").performClick()
        compose.onNodeWithText("Set up (1.4 GB download)").assertIsEnabled().performClick()
        compose.runOnIdle {
            assert(container.modelStore.selected(app.stillwater.ai.models.UseCase.ISOLATE_PART).value)
            container.modelStore.cancelSetup(app.stillwater.ai.models.UseCase.ISOLATE_PART)
        }
    }

    @Test fun `with the model ready Start enqueues the job and is disabled for unknown instruments`() {
        var started: String? = null
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                IsolatePartSheet(ModelState.Ready(File("m.gguf"), false), listOf("alto sax"), {}, {}) { started = it }
            }
        }
        compose.onNodeWithText("Start").assertIsNotEnabled()
        compose.onNodeWithText("Instrument").performTextInput("kazoo")
        compose.onNodeWithText("Not available for this instrument").assertExists()
        compose.onNodeWithText("Start").assertIsNotEnabled()
        compose.onNodeWithText("kazoo").performTextReplacement("")
        compose.onNodeWithText("alto sax").performClick()
        compose.onNodeWithText("Start").assertIsEnabled().performClick()
        assertEquals("alto sax", started)
    }

    @Test fun `Start from the entry enqueues one job for the recording`() {
        val useCase = app.stillwater.ai.models.UseCase.ISOLATE_PART
        val store = container.modelStore
        container.aiSettings.setEnabled(true)
        val file = store.defaultFile(useCase)
        file.parentFile!!.mkdirs()
        file.writeText("GGUF")
        store.finishSetup(useCase)
        try {
            entry()
            compose.onNodeWithText("Isolate a part…").performClick()
            compose.onNodeWithText("Clarinet").performClick()
            compose.onNodeWithText("Start").performClick()
            val wm = WorkManager.getInstance(ApplicationProvider.getApplicationContext<StillwaterApp>())
            val infos = wm.getWorkInfosByTag(PartIsolationScheduler.recordTag("rec1")).get()
            assertEquals(1, infos.size)
            assertEquals(listOf("Clarinet"), container.instrumentHistory.recent.value.take(1))
        } finally {
            store.delete(useCase)
        }
    }
}
