package app.stillwater.ui

import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class MusicNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `library remains available with AI enabled and no browser navigation`() {
        val container = ApplicationProvider.getApplicationContext<StillwaterApp>().container
        container.aiSettings.setEnabled(true)
        val vm = AppViewModel(container)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                StillwaterRoot(vm, WindowWidthSizeClass.Expanded)
            }
        }

        compose.onNodeWithText("Files").assertDoesNotExist()
        compose.onNodeWithText("Browser").assertDoesNotExist()
        val addFiles = compose.onNode(hasClickAction() and hasAnyDescendant(hasText("Add files")), useUnmergedTree = true)
        addFiles.assertExists()
        compose.onNodeWithText("Filter").performClick()
        compose.onNodeWithText("Sheet music").performClick()
        compose.onNodeWithText("Sheet music").assertExists()
        compose.onNodeWithContentDescription("AI assistant").performClick()
        compose.onNodeWithText("Assistant").assertExists()
        compose.onNodeWithText("Open browser").assertDoesNotExist()
        compose.onNodeWithContentDescription("Collapse assistant sidebar").performClick()
        addFiles.performClick()
        compose.onNodeWithText("Choose videos, PDFs or other files").assertExists()
    }

    @Test fun `the app has no registered browser tools`() {
        val container = ApplicationProvider.getApplicationContext<StillwaterApp>().container
        assertFalse(container.aiActions.actions.any { it.id.startsWith("browser_") })
    }
}
