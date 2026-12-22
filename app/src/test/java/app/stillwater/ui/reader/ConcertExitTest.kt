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

    @Test fun `any piece can be chosen from the list, which keeps the controls open meanwhile`() {
        val shown = mutableStateOf(true)
        val chosen = mutableListOf<Int>()
        val setlist = ConcertSetlist("2 / 3", {}, {}, {}, pieces = listOf("Allemande", "Gavotte", "Gigue"), index = 1, onPiece = { chosen += it }) { _, _, _ -> }
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ReaderFrame(
                    title = "Gavotte", pageLabel = null, onBack = {}, concert = true, concertControlsShown = shown.value,
                    onHideConcertControls = { shown.value = false }, setlist = setlist,
                ) { Text("Score content") }
            }
        }
        compose.onNodeWithText("Gigue").assertDoesNotExist()
        compose.onNodeWithText("2 / 3").performClick()
        compose.onNodeWithText("Allemande").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(CONCERT_CONTROLS_MS * 2)
        compose.onNodeWithText("Gigue").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(2), chosen) }
        compose.onNodeWithText("Allemande").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(CONCERT_CONTROLS_MS + 100)
        compose.runOnIdle { assertEquals("the controls hide on their own again", false, shown.value) }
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
