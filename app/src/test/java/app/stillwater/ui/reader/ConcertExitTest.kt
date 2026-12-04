package app.stillwater.ui.reader

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.ui.concerts.ConcertSetlist
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConcertExitTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `exit is visible without summoning controls and keeps the reader open`() {
        val concert = mutableStateOf(true)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ReaderFrame(
                    title = "Gavotte", pageLabel = "3 / 8", onBack = { error("Reader closed") },
                    concert = concert.value, onExitConcert = { concert.value = false },
                ) { Text("Score content") }
            }
        }

        val exit = compose.onNodeWithContentDescription("Exit Concert Mode")
        exit.assertIsDisplayed().performClick()

        exit.assertDoesNotExist()
        compose.onNodeWithText("Score content").assertIsDisplayed()
        compose.onNodeWithText("3 / 8").assertIsDisplayed()
    }

    @Test fun `the setlist can end with one tap while the controls are hidden or open`() {
        var ended = 0
        val shown = mutableStateOf(false)
        val setlist = ConcertSetlist("2 / 7", {}, {}, { ended++ }) { _, _, _ -> }
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ReaderFrame(
                    title = "Gavotte", pageLabel = null, onBack = {}, concert = true,
                    concertControlsShown = shown.value, onExitConcert = setlist.onEnd, setlist = setlist,
                ) { Text("Score content") }
            }
        }
        val exit = compose.onNodeWithContentDescription("End concert")

        exit.assertIsDisplayed().performClick()
        compose.runOnIdle { shown.value = true }
        compose.onNodeWithContentDescription("Next piece").assertIsDisplayed()
        exit.assertIsDisplayed().performClick()

        compose.runOnIdle { assertEquals(2, ended) }
    }
}
