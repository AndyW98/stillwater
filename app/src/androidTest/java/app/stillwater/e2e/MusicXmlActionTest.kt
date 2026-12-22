package app.stillwater.e2e

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.score.PlayAlongSources
import app.stillwater.versions.FileLinkEntity
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * E2E-04 (#123): the PDF reader's MusicXML action stays visible outside Concert Mode, is hidden inside it and comes
 * back after leaving it.
 *
 * Linking a PDF to its MusicXML is done by the AI conversion, which needs a provider and a key. There is no
 * AI-free way to create the link in the UI, so the linked case writes the same `musicxml_of` link the converter
 * does ([PlayAlongSources.RELATION]) straight into the database. The convert case needs only the AI master switch.
 */
class MusicXmlActionTest : E2eBase() {

    /** The id of the ready library file whose title contains [titlePart], waiting for its import to finish. */
    private fun idOf(titlePart: String): String {
        var id: String? = null
        waitFor(60_000) {
            id = runBlocking { container.localLibrary.allReady() }.firstOrNull { it.title.contains(titlePart, ignoreCase = true) }?.id
            id != null
        }
        return checkNotNull(id)
    }

    private fun openReaderOptions() {
        rule.onNodeWithContentDescription("Reader options").performClick()
    }

    @Smoke
    @Test fun e2e04a_switchActionVisibleOutsideConcertMode() {
        launchWithShare(pdf("Alpha Etude"), musicXml("Gamma Scale"))
        waitForLibrary("Alpha", "Gamma")
        runBlocking {
            container.versionDao.link(FileLinkEntity(fromId = idOf("Gamma"), toId = idOf("Alpha"), relation = PlayAlongSources.RELATION))
        }

        openFromLibrary("Alpha")
        waitForPage("Page 1 of 3")
        waitFor(30_000) { showsDesc("View") && shows("MIDI") }

        // Switch and come back: the chooser never disappears.
        clickText("MusicXML")
        waitFor(30_000) { showsView("MusicXML") }
        clickText("Page")
        waitFor(30_000) { showsView("Page") }

        // Concert Mode may hide it...
        openReaderOptions()
        rule.onNodeWithText("Concert Mode").performClick()
        waitFor { showsDesc("Exit Concert Mode") }
        waitFor { !showsDesc("View") }

        // ...and leaving it brings it back.
        rule.onNodeWithContentDescription("Exit Concert Mode").performClick()
        waitFor(30_000) { showsDesc("View") }
    }

    private fun showsView(label: String) =
        rule.onAllNodes(hasText(label) and isSelected()).fetchSemanticsNodes().isNotEmpty()

    @Smoke
    @Test fun e2e04b_convertActionVisibleWhenNotLinked() {
        container.aiSettings.setEnabled(true) // the AI master switch; conversion is offered only when it is on
        launchWithShare(pdf("Alpha Etude"))
        openFromLibrary("Alpha")
        waitForPage("Page 1 of 3")
        waitFor(30_000) { shows("Convert to MusicXML") }

        openReaderOptions()
        rule.onNodeWithText("Concert Mode").performClick()
        waitFor { showsDesc("Exit Concert Mode") }
        waitFor { !shows("Convert to MusicXML") }

        rule.onNodeWithContentDescription("Exit Concert Mode").performClick()
        waitFor(30_000) { shows("Convert to MusicXML") }
    }
}
