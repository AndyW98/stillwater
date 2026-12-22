package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import app.stillwater.versions.InkLayer
import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpLinkStore
import app.stillwater.versions.JumpLinks
import app.stillwater.versions.JumpSpot
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionRef
import app.stillwater.versions.Versions
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Placing, following and removing repeat and D.S. links in the reader (#32), with fake pages and storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp")
@OptIn(ExperimentalTestApi::class)
class JumpLinksUiTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private class Pages(private val count: Int) : PdfPages {
        override fun open(fd: ParcelFileDescriptor): PdfDoc = object : PdfDoc {
            override val pageCount = count
            override fun renderPage(index: Int, maxEdge: Int): Bitmap = Bitmap.createBitmap(maxEdge * 5 / 7, maxEdge, Bitmap.Config.ARGB_8888)
            override fun pageText(index: Int): String? = null
            override fun close() = fd.close()
        }
    }

    private class Links(initial: Map<String, List<JumpLink>> = emptyMap()) : JumpLinkStore {
        val sets = MutableStateFlow(initial)
        override fun observe(fileId: String) = sets
        override suspend fun save(fileId: String, sets: Map<String, List<JumpLink>>) { this.sets.value += sets }
    }

    private class FakeVersions(nodes: List<VersionNode>) : Versions<String> {
        val nodes = MutableStateFlow(nodes)
        override fun observe(fileId: String) = nodes
        override suspend fun save(fileId: String, parent: VersionRef?, layer: InkLayer<String>, name: String?): String {
            nodes.value += VersionNode("saved", parent, name, "Phone", 99, available = true, local = true)
            return "saved"
        }
        override fun layerFile(node: VersionNode) = null
    }

    private object Ink : InkCanvas<String> {
        override fun draw(canvas: Canvas, strokes: List<String>, pageWidthPx: Float) = Unit
        override fun hits(stroke: String, x: Float, y: Float, radius: Float) = false
        override fun splitOutside(stroke: String, x: Float, y: Float, radius: Float): List<String>? = null
        @Composable
        override fun Input(
            tool: InkTool, fingerDraws: Boolean, onStroke: (String) -> Unit, onErase: (Float, Float) -> Unit,
            modifier: Modifier, onEraseGesture: (Boolean) -> Unit,
        ) = Box(modifier)
    }

    private fun setMode(mode: ReadingMode) = ReaderLayoutPrefs(ApplicationProvider.getApplicationContext(), "").setMode(mode)

    @After fun resetMode() = setMode(ReadingMode.SCROLL)

    private fun show(links: Links, nodes: List<VersionNode> = emptyList(), last: Int = 0, writable: Boolean = true): PdfReaderViewModel<String> {
        val f = tmp.newFile("score.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val vm = PdfReaderViewModel(
            OpenTarget.Pdf(Uri.fromFile(f).toString(), "Minuet", last, false), Pages(4), onPage = {},
            fileId = "score", versions = FakeVersions(nodes), jumpStore = links.takeIf { writable },
        )
        compose.setContent {
            StillwaterTheme(Palettes.default) { Box(Modifier.size(500.dp, 800.dp)) { ReaderContent(vm, "Minuet", Ink, onBack = {}) } }
        }
        waitForPage(last + 1)
        return vm
    }

    private fun waitForPage(n: Int) = compose.waitUntil("Page $n of 4", 30_000) {
        compose.onAllNodesWithText("Page $n of 4").fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitFor(description: String) = compose.waitUntil(description, 30_000) {
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }

    private fun press(key: Key) {
        compose.waitUntil(30_000) {
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun tapPage(n: Int, x: Float, y: Float) {
        waitFor("Place on page $n")
        val page = compose.onNodeWithContentDescription("Place on page $n")
        val size = page.fetchSemanticsNode().size // the whole page; touch input's own size is only the part on screen
        page.performTouchInput { click(Offset(size.width * x, size.height * y)) }
        compose.waitForIdle()
    }

    private fun openEditor() {
        compose.onNodeWithContentDescription("Reader options").performClick()
        compose.onNodeWithText("Repeat and D.S. links").performClick()
        compose.waitForIdle()
    }

    private val repeat = JumpLink("r", JumpKind.REPEAT, JumpSpot(1, 0.5f, 0.2f), JumpSpot(0, 0.5f, 0.1f))

    @Test fun aPlacedLinkIsSavedAndThePedalFollowsItOnce() {
        val links = Links()
        show(links)
        openEditor()
        compose.onNodeWithText("Repeat").performClick()
        compose.onNodeWithContentDescription("Next page").performClick()
        waitForPage(2)
        tapPage(2, 0.5f, 0.2f)
        compose.onNodeWithText("Go to the page it jumps to, then tap the spot").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous page").performClick()
        waitForPage(1)
        tapPage(1, 0.25f, 0.1f)
        compose.waitUntil(30_000) { links.sets.value.isNotEmpty() }
        val saved = links.sets.value.getValue(JumpLinks.ORIGINAL).single()
        assertEquals(JumpKind.REPEAT, saved.kind)
        assertEquals(1, saved.from.page)
        assertEquals(0.5f, saved.from.x, 0.01f)
        assertEquals(0.2f, saved.from.y, 0.01f)
        assertEquals(0, saved.to.page)
        assertEquals(0.25f, saved.to.x, 0.01f)
        compose.onNodeWithText("Done").performClick()

        press(Key.PageDown)
        waitForPage(2)
        press(Key.PageDown)
        waitForPage(1)
        compose.onNodeWithText("Back to page 2").assertIsDisplayed()
        press(Key.PageDown)
        waitForPage(2)
        press(Key.PageDown)
        waitForPage(3)
    }

    @Test fun tappingALinkJumpsAndTheBackButtonReturns() {
        show(Links(mapOf(JumpLinks.ORIGINAL to listOf(repeat))), last = 1)
        waitFor("Repeat: jump to page 1")
        compose.onNodeWithContentDescription("Repeat: jump to page 1").performClick()
        waitForPage(1)
        compose.onNodeWithText("Back to page 2").performClick()
        waitForPage(2)
        assertTrue(compose.onAllNodesWithText("Back to page 2").fetchSemanticsNodes().isEmpty())
    }

    @Test fun inHalfPagesATapOnALinkJumpsInsteadOfTurning() {
        setMode(ReadingMode.HALF_PAGE)
        show(Links(mapOf(JumpLinks.ORIGINAL to listOf(repeat.copy(to = JumpSpot(3, 0.5f, 0.1f))))), last = 1)
        waitFor("Repeat: jump to page 4")
        compose.onAllNodesWithContentDescription("Repeat: jump to page 4")[0].performClick()
        waitForPage(4)
        press(Key.PageUp) // back over the jump
        waitForPage(2)
    }

    @Test fun halfPagesCanPlaceLinksToo() {
        setMode(ReadingMode.HALF_PAGE)
        val links = Links()
        show(links)
        openEditor()
        compose.onNodeWithText("To Coda").performClick()
        waitFor("Place on page 1")
        compose.onAllNodesWithContentDescription("Place on page 1")[0].performTouchInput { click(Offset(width * 0.5f, height * 0.2f)) }
        compose.onNodeWithContentDescription("Next page").performClick()
        waitForPage(2)
        waitFor("Place on page 2")
        compose.onAllNodesWithContentDescription("Place on page 2")[0].performTouchInput { click(Offset(width * 0.5f, height * 0.2f)) }
        compose.waitUntil(30_000) { links.sets.value.isNotEmpty() }
        val saved = links.sets.value.getValue(JumpLinks.ORIGINAL).single()
        assertEquals(JumpKind.TO_CODA to (0 to 1), saved.kind to (saved.from.page to saved.to.page))
    }

    @Test fun removingALinkOnlyChangesTheVersionOnScreen() {
        val node = VersionNode("v1", null, "Lesson", "Phone", 1, available = true, local = true)
        val links = Links(mapOf(JumpLinks.ORIGINAL to listOf(repeat)))
        show(links, listOf(node), last = 1)
        openEditor()
        waitFor("Repeat: jump to page 1")
        compose.onNodeWithContentDescription("Repeat: jump to page 1").performClick()
        compose.onNodeWithText("Repeat: page 2 to page 1").assertIsDisplayed()
        compose.onNodeWithText("Remove link").performClick()
        compose.waitUntil(30_000) { "v1" in links.sets.value }
        assertEquals(mapOf(JumpLinks.ORIGINAL to listOf(repeat), "v1" to emptyList()), links.sets.value)
    }

    @Test fun drawingANewVersionKeepsTheLinks() {
        val vm = show(Links(mapOf(JumpLinks.ORIGINAL to listOf(repeat))))
        compose.waitUntil(30_000) { compose.runOnIdle { vm.jumps.links.value.isNotEmpty() } }
        vm.addStroke(0, "stroke")
        vm.saveVersion("Drawn on")
        compose.waitUntil(30_000) { compose.runOnIdle { vm.selected.value?.id == "saved" } }
        compose.waitForIdle()
        assertEquals(listOf(repeat), vm.jumps.links.value)
    }

    @Test fun concertModeStartsWithEveryLinkDue() {
        val vm = show(Links(mapOf(JumpLinks.ORIGINAL to listOf(repeat))), last = 1)
        compose.waitUntil(30_000) { compose.runOnIdle { vm.jumps.links.value.isNotEmpty() } }
        compose.runOnIdle { vm.jumps.take(repeat); vm.enterConcertMode() }
        assertEquals(JumpRun(), vm.jumps.run.value)
        assertEquals(null, vm.jumpEditor.value)
    }

    @Test fun anotherDevicesScoreOffersNoLinks() {
        show(Links(), writable = false)
        compose.onNodeWithContentDescription("Reader options").performClick()
        assertTrue(compose.onAllNodesWithText("Repeat and D.S. links").fetchSemanticsNodes().isEmpty())
    }
}
