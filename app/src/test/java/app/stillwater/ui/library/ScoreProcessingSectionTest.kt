package app.stillwater.ui.library

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.core.model.FileKind
import app.stillwater.score.ScorePipeline
import app.stillwater.score.ScorePipeline.Change
import app.stillwater.score.ScoreProcessing
import app.stillwater.score.ScoreProvenance
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScoreProcessingSectionTest {
    @get:Rule val compose = createComposeRule()

    private val changes = listOf(Change(2, "following every staff", true), Change(3, "faster reading", false))
    private var asked = 0

    private fun show(version: Int?, reconversion: Reconversion = Reconversion.AVAILABLE) {
        val made = version?.let { ScoreProvenance(it, "3.4.0", "vision-1", 0, 2, 1) }
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                ScoreProcessingSection(
                    ScoreProcessing("xml", "pdf", made, ScorePipeline.status(made, changes)), reconversion, { asked++ }, changes,
                )
            }
        }
    }

    private fun shown(text: String) = compose.onNodeWithText(text, substring = true).assertExists()
    private fun absent(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test fun `an outdated score says what it was made with, why to convert again, and only does so when asked`() {
        show(1)
        shown("Update available")
        shown("Converting again may add: following every staff.")
        shown("Converted with Stillwater 3.4.0 · vision-1")
        shown("Conversion version 1. The current one is 3.")
        assertEquals(0, asked)
        compose.onNodeWithText("Convert again…").performClick()
        assertEquals(1, asked)
    }

    @Test fun `a compatible older score has no update notice`() {
        show(2)
        shown("Older, still compatible")
        absent("Update available")
        absent("may add")
    }

    @Test fun `a current score has nothing to do`() {
        show(3)
        shown("Up to date")
        absent("Convert again")
    }

    @Test fun `an unknown version isn't called outdated`() {
        show(null)
        shown("Conversion version unknown")
        shown("It may be fine as it is.")
        absent("Update available")
        absent("Converted with")
        shown("Convert again…")
    }

    @Test fun `without the original there is no action, only the reason`() {
        show(1, Reconversion.ORIGINAL_MISSING)
        shown("The original isn't in your library")
        absent("Convert again…")
    }

    @Test fun `with AI off there is no action`() {
        show(1, Reconversion.AI_OFF)
        shown("needs the AI assistant, which is off")
        absent("Convert again…")
    }

    @Test fun `converting again needs a ready original PDF and AI on`() {
        val linked = ScoreProcessing("xml", "pdf", null)
        assertEquals(Reconversion.AVAILABLE, reconversion(linked, FileKind.PDF, sourceReady = true, aiOn = true))
        assertEquals(Reconversion.AI_OFF, reconversion(linked, FileKind.PDF, sourceReady = true, aiOn = false))
        assertEquals(Reconversion.NOT_A_PDF, reconversion(linked, FileKind.OTHER, sourceReady = true, aiOn = true))
        assertEquals(Reconversion.ORIGINAL_MISSING, reconversion(linked, FileKind.PDF, sourceReady = false, aiOn = true))
        assertEquals(Reconversion.ORIGINAL_MISSING, reconversion(linked.copy(sourceId = null), null, sourceReady = false, aiOn = true))
    }
}
