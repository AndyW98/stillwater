package app.stillwater.ui.components

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.runtime.mutableStateOf
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProgressButtonTest {
    @get:Rule val compose = createComposeRule()

    private val hasProgress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test fun `idle it is a normal button with no progress semantics that clicks`() {
        var clicks = 0
        compose.setContent { StillwaterTheme(Palettes.default) { ProgressButton("Set up", onClick = { clicks++ }) } }
        compose.onNodeWithText("Set up").assertIsEnabled().performClick()
        assertEquals(1, clicks)
        compose.onNode(hasProgress).assertDoesNotExist()
    }

    @Test fun `running with progress shows the running label and a determinate range`() {
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ProgressButton("Set up", onClick = {}, running = true, progress = 0.34f, runningLabel = "Downloading 34%")
            }
        }
        compose.onNodeWithText("Downloading 34%").assertExists()
        compose.onNodeWithText("Set up").assertDoesNotExist()
        val info = compose.onNode(hasProgress).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.34f, info.current, 0.001f)
        assertEquals(0f..1f, info.range)
    }

    @Test fun `running without progress is indeterminate`() {
        compose.setContent {
            StillwaterTheme(Palettes.default) { ProgressButton("Update", onClick = {}, running = true, runningLabel = "Updating…") }
        }
        val info = compose.onNode(hasProgress).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(ProgressBarRangeInfo.Indeterminate, info)
    }

    @Test fun `tapping while running cancels when onCancel is given`() {
        var cancels = 0
        var clicks = 0
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ProgressButton("Go", onClick = { clicks++ }, running = true, progress = 0.5f, runningLabel = "Working…", onCancel = { cancels++ })
            }
        }
        compose.onNodeWithText("Working…").performClick()
        assertEquals(1, cancels)
        assertEquals(0, clicks)
    }

    @Test fun `tapping while running does nothing without onCancel`() {
        var clicks = 0
        compose.setContent {
            StillwaterTheme(Palettes.default) { ProgressButton("Go", onClick = { clicks++ }, running = true, runningLabel = "Working…") }
        }
        compose.onNodeWithText("Working…").performClick()
        assertEquals(0, clicks)
    }

    @Test fun `it goes from idle to running and back`() {
        val running = mutableStateOf(false)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ProgressButton("Test", onClick = {}, running = running.value, runningLabel = "Speaking…")
            }
        }
        compose.onNodeWithText("Test").assertExists()
        compose.runOnIdle { running.value = true }
        compose.onNodeWithText("Speaking…").assertExists()
        compose.runOnIdle { running.value = false }
        compose.onNodeWithText("Test").assertExists()
        assertTrue(true)
    }
}
