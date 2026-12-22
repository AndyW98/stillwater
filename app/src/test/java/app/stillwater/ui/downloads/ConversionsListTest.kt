package app.stillwater.ui.downloads

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.conversions.ConversionBatchEntity
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.conversions.ConversionKind
import app.stillwater.conversions.ConversionState
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConversionsListTest {
    @get:Rule val compose = createComposeRule()

    private fun batch(id: String, label: String, at: Long) =
        ConversionBatchEntity(id, label, ConversionKind.MUSICXML, "selection", "Vision (model)", true, at)

    private fun job(id: String, batch: String, title: String, state: ConversionState, position: Int = 0, at: Long = 1L) =
        ConversionJobEntity(
            id = id, batchId = batch, kind = ConversionKind.MUSICXML, sourceId = "src-$id", sourceTitle = title,
            position = position, requestKey = "k-$id", connectionId = "c", connectionFingerprint = "f",
            startPage = 0, pageCount = 2, state = state, createdAt = at,
        )

    @Test fun `batches group their items, newest first, and a retry replaces the attempt it retries`() {
        val old = batch("b1", "Bach", 1)
        val bulk = batch("b2", "3 scores to MusicXML", 2)
        val failed = job("f", "b2", "Fugue", ConversionState.FAILED, position = 1, at = 2)
        val views = ConversionBatchView.group(listOf(old, bulk), listOf(
            job("a", "b1", "Bach", ConversionState.COMPLETED),
            job("x", "b2", "Prelude", ConversionState.COMPLETED, position = 0, at = 2),
            failed,
            job("y", "b2", "Gigue", ConversionState.RUNNING, position = 2, at = 2).copy(progress = 50),
            failed.copy(id = "f2", retryOf = "f", state = ConversionState.QUEUED, createdAt = 3),
        ))
        assertEquals(listOf("b2", "b1"), views.map { it.batch.id })
        val view = views.first()
        assertEquals(listOf("x", "f2", "y"), view.jobs.map { it.id })
        assertEquals(1, view.completed)
        assertEquals(2, view.active)
        assertEquals(0.5f, view.progress, 0.001f)
        assertEquals("1 of 3 done · Vision (model)", view.summary)
    }

    @Test fun `status text says where each conversion is`() {
        val running = job("a", "b", "A", ConversionState.RUNNING)
        assertEquals("Converting…", conversionStatusText(running))
        assertEquals("Converting 35%", conversionStatusText(running.copy(progress = 35)))
        assertEquals("Saving the draft…", conversionStatusText(running.copy(saving = true)))
        assertEquals("Queued", conversionStatusText(running.copy(state = ConversionState.QUEUED)))
        assertEquals("Failed: Timed out", conversionStatusText(running.copy(state = ConversionState.FAILED, message = "Timed out")))
    }

    @Test fun `a billed retry asks first, a finished job opens its draft and finished jobs can be cleared`() {
        val retried = mutableListOf<Pair<String, Boolean>>()
        val opened = mutableListOf<String>()
        var cleared = 0
        val views = ConversionBatchView.group(
            listOf(batch("b1", "Bach", 1), batch("b2", "Fugue", 2)),
            listOf(
                job("done", "b1", "Bach", ConversionState.COMPLETED).copy(resultFileId = "xml"),
                job("billed", "b2", "Fugue", ConversionState.FAILED, at = 2).copy(chargePossible = true, message = "Timed out"),
            ),
        )
        val actions = ConversionActions(
            cancel = {}, cancelBatch = {}, retry = { id, approve -> retried += id to approve },
            open = { opened += it }, clearFinished = { cleared++ },
        )
        compose.setContent {
            StillwaterTheme(Palettes.default) { LazyColumn { conversionsSection(views, actions) } }
        }
        compose.onNodeWithContentDescription("Retry").performClick()
        compose.onNodeWithText("may charge again", substring = true).assertExists()
        compose.onNodeWithText("Convert again").performClick()
        assertEquals(listOf("billed" to true), retried)

        compose.onNodeWithContentDescription("Open MusicXML").performClick()
        assertEquals(listOf("xml"), opened)
        compose.onNodeWithText("Clear finished").performClick()
        assertEquals(1, cleared)
    }

    @Test fun `an empty queue explains what shows up here`() {
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                LazyColumn { conversionsSection(emptyList(), ConversionActions({}, {}, { _, _ -> }, {}, {})) }
            }
        }
        compose.onNodeWithText("No conversions").assertExists()
    }

    @Test fun `a finished batch retries what's left and asks before sending pages again`() {
        val retried = mutableListOf<Pair<String, Boolean>>()
        val views = ConversionBatchView.group(listOf(batch("b", "3 scores to MusicXML", 1)), listOf(
            job("a", "b", "Prelude", ConversionState.COMPLETED),
            job("f", "b", "Fugue", ConversionState.FAILED, position = 1).copy(chargePossible = true),
            job("g", "b", "Gigue", ConversionState.CANCELLED, position = 2),
        ))
        assertEquals(1, views.single().chargedAgain)
        val actions = ConversionActions({}, {}, { _, _ -> }, {}, {}, retryBatch = { id, approve -> retried += id to approve })
        compose.setContent { StillwaterTheme(Palettes.default) { LazyColumn { conversionsSection(views, actions) } } }
        compose.onNodeWithText("Retry 2 not finished").performClick()
        compose.onNodeWithText("Pages of 1 score were already sent", substring = true).assertExists()
        compose.onNodeWithText("Only the others").performClick()
        compose.onNodeWithText("Retry 2 not finished").performClick()
        compose.onNodeWithText("Convert again").performClick()
        assertEquals(listOf("b" to false, "b" to true), retried)
    }
}
