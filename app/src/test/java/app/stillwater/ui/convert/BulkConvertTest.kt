package app.stillwater.ui.convert

import android.os.Looper
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.conversions.BulkPlan
import app.stillwater.conversions.BulkScore
import app.stillwater.conversions.BulkStarted
import app.stillwater.conversions.ConvertedState
import app.stillwater.conversions.ConversionRequest
import app.stillwater.core.model.ContentRole
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.data.db.PdfDetailsEntity
import app.stillwater.score.PlayAlongSources
import app.stillwater.ui.AppViewModel
import app.stillwater.ui.Screen
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import app.stillwater.versions.FileLinkEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The whole way from the library to the queue (#121), in the real app shell with the real library and queue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class BulkConvertTest {
    @get:Rule val compose = createComposeRule()
    private val c = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    private fun file(id: String, title: String, role: ContentRole? = ContentRole.SHEET_MUSIC, kind: FileKind = FileKind.PDF) = runBlocking {
        c.db.localFiles().insert(LocalFileEntity(
            id = id, title = title, titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.REFERENCE,
            input = "", sourceUrl = null, location = "content://docs/$id", folderId = null, sizeBytes = 1, mimeType = "application/pdf",
            thumbnailPath = null, addedAt = 1, status = IngestStatus.READY, progress = null, error = null, kind = kind,
        ))
        c.db.details().upsertPdf(PdfDetailsEntity(id, 4))
        c.localLibrary.setRole(listOf(id), role)
    }

    private fun connect() = runBlocking {
        c.db.ai().upsertConnection(AiConnectionEntity(
            "vision", "Vision", AiProviderType.OPENAI_COMPATIBLE, "http://127.0.0.1:1/v1", "model", null,
            canSeeImages = true, isDefault = true, createdAt = 0,
        ))
    }

    private fun shell(ai: Boolean = true): AppViewModel {
        c.aiSettings.setEnabled(ai)
        val vm = AppViewModel(c)
        compose.setContent { StillwaterTheme(Palettes.default) { StillwaterRoot(vm, WindowWidthSizeClass.Expanded) } }
        return vm
    }

    /** Library and queue updates come back through the main looper, which the Compose clock doesn't run by itself. */
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun waitForText(text: String) =
        waitFor { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForQueue(vm: AppViewModel) = waitFor { vm.screen.value == Screen.Conversions }

    private fun row(title: String) = compose.onNode(isToggleable() and hasText(title))
    private fun jobs() = runBlocking { c.db.conversions().observeJobs().first() }
    private fun batches() = runBlocking { c.db.conversions().observeBatches().first() }

    @Test fun `three selected scores are reviewed, confirmed and queued as one batch`() {
        connect()
        listOf("a" to "Allemande", "b" to "Bourree", "g" to "Gigue").forEach { (id, title) -> file(id, title) }
        val vm = shell()
        waitFor { vm.videos.value.orEmpty().size == 3 }
        compose.runOnIdle { listOf("a", "b", "g").forEach(vm::toggleSelect) }
        compose.onNodeWithContentDescription("More actions").performClick()
        compose.onNodeWithText("Convert to MusicXML…").performClick()

        waitForText("Sends 12 pages to Vision (model).")
        assertTrue("nothing is queued by the review", jobs().isEmpty())
        row("Bourree").assertIsOn().performClick()
        compose.onNodeWithText("Sends 8 pages to Vision (model).").assertExists()
        row("Bourree").performClick()
        compose.onNodeWithText("Convert 3 scores").performClick()

        waitForQueue(vm)
        waitForText("3 scores to MusicXML")
        assertEquals(listOf("a", "b", "g"), jobs().map { it.sourceId })
        assertEquals(ConversionRequest.ORIGIN_SELECTION, batches().single().origin)
        assertTrue(batches().single().costApproved)
        compose.runOnIdle { vm.back() }
        assertEquals("the review isn't on the way back", Screen.Library, vm.screen.value)
    }

    @Test fun `convert all leaves out converted scores and doesn't tick files of unknown type`() {
        connect()
        file("a", "Allemande")
        file("d", "Done")
        file("u", "Untyped", role = null)
        file("t", "Theory book", role = ContentRole.BOOK)
        file("xml", "Done (MusicXML)", kind = FileKind.OTHER)
        runBlocking { c.versionDao.link(FileLinkEntity("xml", "d", PlayAlongSources.RELATION)) }
        val vm = shell()
        compose.onNodeWithContentDescription("Actions").performClick()
        compose.onNodeWithText("Convert all PDFs…").performClick()

        waitForText("Sends 4 pages")
        row("Allemande").assertIsOn()
        row("Untyped").assertIsOff()
        row("Done").assertDoesNotExist()
        val list = compose.onNode(hasScrollAction() and androidx.compose.ui.test.hasAnyDescendant(hasText("Allemande")))
        list.performScrollToNode(hasText("Theory book"))
        compose.onNodeWithText("Not marked as sheet music").assertExists()

        compose.onNodeWithText("All scores").performClick()
        row("Done").assertIsOff()
        compose.onNodeWithText("Convert 1 score").performClick()
        waitForQueue(vm)
        assertEquals(listOf("a"), jobs().map { it.sourceId })
        assertEquals(ConversionRequest.ORIGIN_CONVERT_ALL, batches().single().origin)
    }

    @Test fun `without a connection that sees images nothing can start`() {
        file("a", "Allemande")
        val vm = shell()
        compose.runOnIdle { vm.convertAllPdfs() }
        waitForText("Add an AI connection that can see images")
        compose.onNodeWithText("Convert 1 score").assertIsNotEnabled()
    }

    @Test fun `with AI off the library offers no conversions`() {
        file("a", "Allemande")
        val vm = shell(ai = false)
        waitFor { vm.videos.value.orEmpty().size == 1 }
        compose.onNodeWithContentDescription("Actions").assertDoesNotExist()
        compose.runOnIdle { vm.toggleSelect("a") }
        compose.onNodeWithContentDescription("More actions").performClick()
        compose.onNodeWithText("Music details…").assertExists()
        compose.onNodeWithText("Convert to MusicXML…").assertDoesNotExist()
    }

    @Test fun `deselecting everything disables the button and select all brings it back`() {
        connect()
        file("a", "Allemande")
        file("b", "Bourree")
        val vm = shell()
        compose.runOnIdle { vm.convertAllPdfs() }
        waitForText("2 OF 2 SELECTED")
        compose.onNodeWithText("Deselect all").performClick()
        compose.onNodeWithText("Convert").assertIsNotEnabled()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Convert 2 scores").assertIsEnabled()
    }

    @Test fun `each filter lists its own scores and only listed ones are converted`() {
        val plan = BulkPlan(listOf(
            BulkScore("new", "New", 2),
            BulkScore("old", "Old", 3, ConvertedState.ALL_PAGES, outdated = true),
            BulkScore("done", "Done", 4, ConvertedState.ALL_PAGES),
        ), emptyList())
        val first = BulkReview(convertAll = true, plan = plan, ticked = BulkReview.firstTicks(plan, convertAll = true))
        assertEquals(listOf("new"), first.chosen.map { it.id })
        assertEquals(2, first.alreadyConverted)
        val outdated = first.copy(filter = BulkFilter.OUTDATED)
        assertEquals(listOf("old"), outdated.listed.map { it.id })
        assertTrue("nothing paid is ticked for the person", outdated.chosen.isEmpty())
        assertEquals(3, outdated.copy(ticked = outdated.ticked + "old").pagesToSend)
        assertEquals(3, first.copy(filter = BulkFilter.ALL).listed.size)
    }

    @Test fun `the message says what was queued, saved and left out`() {
        assertEquals("Converting 3 scores", BulkStarted(3, 0, 0).message())
        assertEquals("Converting 1 score. Saving 2 finished drafts. Left out 1 score that changed since the review", BulkStarted(1, 2, 1).message())
        assertEquals("Saving 1 finished draft", BulkStarted(0, 1, 0).message())
        assertEquals("Nothing was queued. Left out 1 score that changed since the review", BulkStarted(0, 0, 1).message())
    }
}
