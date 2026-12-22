package app.stillwater.e2e

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.conversions.ConversionState
import app.stillwater.score.PlayAlongSources
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test

/**
 * E2E-07 (#121): converting several PDFs at once, with the real queue, WorkManager, PDF renderer and library. Only
 * the provider is a stand-in on the device itself ([FakeVisionServer]), so nothing is sent anywhere or billed.
 */
class BulkConversionJourneyTest : E2eBase() {
    private val server = FakeVisionServer()

    @After fun stopServer() = server.close()

    private fun connect() {
        container.aiSettings.setEnabled(true)
        runBlocking {
            container.db.ai().upsertConnection(AiConnectionEntity(
                "e2e", "Test provider", AiProviderType.OPENAI_COMPATIBLE, server.baseUrl, "test-model", null,
                canSeeImages = true, isDefault = true, createdAt = 0,
            ))
        }
    }

    private fun states() = runBlocking { container.conversions.jobs().first() }.map { it.state }
    private fun count(state: ConversionState) = states().count { it == state }
    private fun drafts(title: String) = runBlocking {
        val id = container.localLibrary.allReady().single { it.title.equals(title, ignoreCase = true) }.id
        container.versionDao.linkedFrom(id, PlayAlongSources.RELATION).size
    }

    /** Confirms the review, once the "Adding 3 files…" message from the import no longer covers the button. */
    private fun startConversion() {
        waitFor { !shows("Adding", substring = true) }
        clickText("Convert 3 scores")
        waitFor(60_000) { shows("3 scores to MusicXML") }
    }

    /** Select three scores, review, convert; one is refused, and only that one is retried. */
    @Smoke
    @Test fun e2e07a_selectedScoresConvertAndTheFailedOneIsRetried() {
        connect()
        val titles = listOf("Alpha Etude", "Beta Etude", "Gamma Etude")
        launchWithShare(*titles.map { pdf(it, pages = 1) }.toTypedArray())
        waitForLibrary(*titles.toTypedArray())
        rule.onAllNodesWithText("Alpha", substring = true).onFirst().performTouchInput { longClick() }
        waitFor { showsDesc("More actions") }
        for (t in titles.drop(1)) {
            scrollLibraryTo(t)
            rule.onAllNodesWithText(t, substring = true).onFirst().performClick()
        }
        server.answering = false
        server.refuseNext = 1
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Convert to MusicXML…").performClick()

        waitFor(60_000) { shows("Sends 3 pages to Test provider", substring = true) }
        check(server.requests.isEmpty()) { "The review sent something" }
        startConversion()

        // One runs while the others wait, and leaving the screen changes nothing.
        waitFor(60_000) { server.requests.size == 1 }
        check(count(ConversionState.QUEUED) == 2) { "Expected two waiting: ${states()}" }
        recreateActivity()
        waitFor(60_000) { shows("3 scores to MusicXML") }

        server.answering = true
        waitFor(120_000) { count(ConversionState.COMPLETED) == 2 && count(ConversionState.FAILED) == 1 }
        closeActivity()
        launchPlain()
        waitFor(60_000) { showsDesc("Actions") }
        rule.onNodeWithContentDescription("Actions").performClick()
        clickText("Conversions")
        waitFor { shows("2 of 3 done", substring = true) }

        clickText("Retry 1 not finished")
        clickText("Convert again")
        waitFor(120_000) { count(ConversionState.COMPLETED) == 3 }
        check(server.requests.size == 4) { "Each page is sent once, plus the retry: ${server.requests.size}" }
        titles.forEach { check(drafts(it) == 1) { "$it has ${drafts(it)} MusicXML drafts" } }
    }

    /** Convert all PDFs, cancel the batch while the first is running: nothing else is sent. */
    @Test fun e2e07b_convertAllCanBeCancelled() {
        connect()
        launchWithShare(pdf("Alpha Etude", pages = 1), pdf("Beta Etude", pages = 1), pdf("Gamma Etude", pages = 1))
        waitForLibrary("Alpha", "Beta", "Gamma")
        server.answering = false
        rule.onNodeWithContentDescription("Actions").performClick()
        rule.onNodeWithText("Convert all PDFs…").performClick()
        waitFor(60_000) { shows("Sends 3 pages to Test provider", substring = true) }
        startConversion()
        waitFor(60_000) { server.requests.size == 1 }

        rule.onNodeWithContentDescription("Cancel the rest").performClick()
        waitFor(60_000) { count(ConversionState.CANCELLED) == 3 }
        server.answering = true
        rule.waitForIdle()
        check(server.requests.size == 1) { "Cancelled scores were sent: ${server.requests.size}" }
        // The originals are still there.
        check(runBlocking { container.localLibrary.allReady() }.size == 3)
    }
}
