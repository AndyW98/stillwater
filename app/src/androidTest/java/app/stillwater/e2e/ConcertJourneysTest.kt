package app.stillwater.e2e

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Test

/** E2E-01 and E2E-02: building, ordering and playing a concert (docs/developer/e2e-tests.md). */
class ConcertJourneysTest : E2eBase() {

    /**
     * E2E-01: import PDFs, add them to a concert, drag an Unordered piece into the performance order, reorder by drag,
     * then leave and reopen the editor, recreate the activity and relaunch the app: the order is still there.
     */
    @DependsOnFix(118)
    @Test fun e2e01_dragReorderPersists() {
        launchWithShare(pdf("Alpha Etude"), pdf("Beta Etude"), pdf("Gamma Etude"))
        createConcertFromLibrary("E2E Recital", "Alpha", "Beta", "Gamma")
        openConcert("E2E Recital")

        // Everything starts Unordered; the menu puts Alpha then Beta in the performance order.
        waitFor { shows("Alpha", substring = true) && shows("Gamma", substring = true) }
        assertProgramme(0, "Alpha", "Beta", "Gamma")
        pieceMenu("Alpha"); rule.onNodeWithText("Add to performance order").performClick()
        waitFor { orderedCount() == 1 }
        pieceMenu("Beta"); rule.onNodeWithText("Add to performance order").performClick()
        waitFor { orderedCount() == 2 }
        assertProgramme(2, "Alpha", "Beta", "Gamma")

        // Drag Gamma (Unordered) up, across the line, to the top of the performance order.
        dragPiece("Gamma", yOf("Alpha") - yOf("Gamma"))
        waitFor { orderedCount() == 3 }
        assertProgramme(3, "Gamma", "Alpha", "Beta")

        // Reorder by drag inside the performance order: Beta to the top.
        dragPiece("Beta", yOf("Gamma") - yOf("Beta"))
        waitFor { yOf("Beta") < yOf("Gamma") }
        assertProgramme(3, "Beta", "Gamma", "Alpha")

        // Leave the editor and reopen it.
        clickBack()
        openConcert("E2E Recital")
        waitFor { orderedCount() == 3 }
        assertProgramme(3, "Beta", "Gamma", "Alpha")

        // Recreate the activity (rotation-style) and look again.
        scenario!!.recreate()
        waitFor { orderedCount() == 3 }
        assertProgramme(3, "Beta", "Gamma", "Alpha")

        // Relaunch the app: the order comes back from the database.
        scenario!!.close()
        launchPlain()
        openConcert("E2E Recital")
        waitFor { orderedCount() == 3 }
        assertProgramme(3, "Beta", "Gamma", "Alpha")
    }

    /** E2E-02: start Concert Mode, go to the next piece, then end the concert and land back on the programme. */
    @Smoke
    @Test fun e2e02_concertModeNextAndExit() {
        launchWithShare(pdf("Alpha Etude"), pdf("Beta Etude"))
        createConcertFromLibrary("E2E Recital", "Alpha", "Beta")
        openConcert("E2E Recital")
        waitFor { shows("Alpha", substring = true) && shows("Beta", substring = true) }
        pieceMenu("Alpha"); rule.onNodeWithText("Add to performance order").performClick()
        waitFor { orderedCount() == 1 }
        pieceMenu("Beta"); rule.onNodeWithText("Add to performance order").performClick()
        waitFor { orderedCount() == 2 }

        clickText("Start concert")
        // Concert Mode: the controls are summoned from the top edge.
        waitFor(60_000) { showsClickLabel("Show controls") }
        clickFirstDisplayed(clickLabel("Show controls"))
        waitFor { shows("1 / 2", substring = true) }
        rule.onNodeWithContentDescription("Next piece").performClick()

        waitFor(60_000) { showsClickLabel("Show controls") }
        clickFirstDisplayed(clickLabel("Show controls"))
        waitFor { shows("2 / 2", substring = true) }

        // End the concert: back in the editor with the programme intact.
        rule.onNodeWithContentDescription("End concert").performClick()
        waitFor(30_000) { shows("Start concert") }
        assertProgramme(2, "Alpha", "Beta")
    }
}
