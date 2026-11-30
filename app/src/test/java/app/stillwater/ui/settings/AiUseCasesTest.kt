package app.stillwater.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.isolation.ModelSetupJobs
import app.stillwater.isolation.ModelState
import app.stillwater.isolation.ModelStore
import app.stillwater.isolation.UseCase
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiUseCasesTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<StillwaterApp>()

    @Test fun `the use cases card only shows with AI on`() {
        val container = app.container
        compose.setContent { StillwaterTheme(Palettes.default) { Column { AiSection() } } }
        compose.onNodeWithText("What do you want to use it for?").assertDoesNotExist()
        compose.runOnIdle { container.aiSettings.setEnabled(true) }
        compose.onNodeWithText("What do you want to use it for?").assertExists()
        compose.onNodeWithText(UseCase.ISOLATE_PART.title).assertExists()
        compose.runOnIdle { container.aiSettings.setEnabled(false) }
    }

    @Test fun `ticking the use case offers Set up, which starts the default download`() {
        var queued = 0
        val jobs = object : ModelSetupJobs {
            override fun enqueue(useCase: UseCase, wifiOnly: Boolean, replace: Boolean) { queued++ }
            override fun cancel(useCase: UseCase) = Unit
        }
        val prefs = app.getSharedPreferences("models-ui-test", android.content.Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = ModelStore(File(tmp.root, "models"), prefs, jobs) { null }
        compose.setContent { StillwaterTheme(Palettes.default) { Column { AiUseCases(store) } } }
        compose.onNodeWithText("1.4 GB download, about 730 MB on the phone").assertExists()
        compose.onNodeWithText("Set up").assertDoesNotExist()
        compose.onNodeWithText(UseCase.ISOLATE_PART.title).performClick()
        compose.onNodeWithText("Set up").performClick()
        compose.runOnIdle {
            assertEquals(1, queued)
            assertTrue(store.state(UseCase.ISOLATE_PART).value is ModelState.Downloading)
        }
        compose.onNodeWithText("Downloading 0%").assertExists()
    }
}
