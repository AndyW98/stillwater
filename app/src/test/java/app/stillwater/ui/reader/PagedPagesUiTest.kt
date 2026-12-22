package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import app.stillwater.ui.shell.ScoreNavigationSidebar
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import app.stillwater.versions.InkLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

/** Half-page and two-up layouts through the real pedal handling. Real ink and rendering need a device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalTestApi::class)
class PagedPagesUiTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private class Pages(private val count: Int, private val beforeRender: () -> Unit = {}) : PdfPages {
        override fun open(fd: ParcelFileDescriptor): PdfDoc = object : PdfDoc {
            override val pageCount = count
            override fun renderPage(index: Int, maxEdge: Int): Bitmap {
                beforeRender()
                return Bitmap.createBitmap(maxEdge * 3 / 4, maxEdge, Bitmap.Config.ARGB_8888)
            }
            override fun pageText(index: Int): String? = null
            override fun close() = fd.close()
        }
    }

    private fun show(
        count: Int, mode: ReadingMode, swapped: Boolean = false, last: Int = 0,
        dividers: HalfDividers = HalfDividers.None, beforeRender: () -> Unit = {},
    ): PdfReaderViewModel<String> {
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", last, false)
        val vm = PdfReaderViewModel<String>(target, Pages(count, beforeRender), onPage = {})
        compose.setContent {
            val ready = vm.state.collectAsStateWithLifecycle().value as? ReaderState.Ready
            DisposableEffect(vm) { vm.reopen(target); onDispose { vm.close() } }
            Box(Modifier.size(400.dp, 700.dp)) {
                if (ready != null) PagedPages(vm, ready, null, InkLayer<String>(), null, swapped, mode, dividers) { _, _ -> }
            }
        }
        compose.waitForIdle()
        return vm
    }

    private fun shown(): List<String> =
        (1..9).flatMap { n -> List(compose.onAllNodesWithContentDescription("Page $n").fetchSemanticsNodes().size) { "$n" } }

    private fun waitForPages(vararg expected: String) {
        compose.waitUntil(10_000) { shown().sorted() == expected.sorted() }
        assertEquals(expected.sorted(), shown().sorted())
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun reopeningTheSameScoreRecoversFromAPageRenderError() {
        val f = tmp.newFile("doc.pdf")
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", 0, false)
        var failRender = false
        val pages = Pages(1) { if (failRender) error("platform renderer failed") }
        val vm = PdfReaderViewModel<String>(target, pages, onPage = {})
        val visible = mutableStateOf(true)
        compose.setContent {
            if (visible.value) {
                val ready = vm.state.collectAsStateWithLifecycle().value as? ReaderState.Ready
                DisposableEffect(vm) { vm.reopen(target); onDispose { vm.close() } }
                Box(Modifier.size(400.dp, 700.dp)) {
                    if (ready != null) Page(vm, 0, 300, null, emptyList(), emptyList(), null)
                }
            }
        }
        waitForPages("1")
        compose.runOnIdle { visible.value = false }
        compose.runOnIdle { failRender = true; visible.value = true }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("Couldn't show page 1").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Couldn't show page 1").assertExists()
        compose.runOnIdle { failRender = false }
        compose.onNodeWithText("Retry page").performClick()
        waitForPages("1")
    }

    @Test fun halfPageTurnsReplaceTheHalfYouFinished() {
        val vm = show(3, ReadingMode.HALF_PAGE)
        waitForPages("1", "1")
        press(Key.PageDown)
        waitForPages("2", "1") // top of page 2 over the bottom of page 1
        press(Key.PageDown)
        waitForPages("2", "2")
        assertEquals(1, (vm.state.value as ReaderState.Ready).currentPage)
        press(Key.PageUp)
        waitForPages("2", "1")
    }

    @Test fun oneVisibleRetryRecoversBothHalvesOfTheSamePage() {
        val failRender = AtomicBoolean(true)
        show(1, ReadingMode.HALF_PAGE, dividers = HalfDividers.None.with(0, .25f)) {
            if (failRender.get()) error("platform renderer failed")
        }
        val retryButtons = compose.onAllNodesWithText("Retry page")
        compose.waitUntil(10_000) { retryButtons.fetchSemanticsNodes().size == 2 }

        val divider = compose.onNodeWithContentDescription("Page divider: drag to move").fetchSemanticsNode().boundsInRoot
        val (top, bottom) = retryButtons.fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertTrue(top.height > 0 && divider.top - top.bottom > divider.height)
        assertTrue(bottom.height > 0 && bottom.top - divider.bottom > divider.height)

        failRender.set(false)
        retryButtons[0].performClick()
        waitForPages("1", "1")
    }

    @Test fun swappedPedalGoesBackInHalfPageMode() {
        show(3, ReadingMode.HALF_PAGE, swapped = true, last = 1)
        waitForPages("2", "2")
        press(Key.PageDown) // swapped: the "next" key goes back
        waitForPages("2", "1")
    }

    @Test fun twoUpShowsPairsThenALonePage() {
        show(3, ReadingMode.TWO_UP)
        waitForPages("1", "2")
        press(Key.DirectionRight)
        waitForPages("3")
        press(Key.DirectionRight)
        waitForPages("3") // already last
        press(Key.DirectionLeft)
        waitForPages("1", "2")
    }

    @Test fun scoreSidebarDoesNotResizeOrTurnTheOpenPage() {
        val f = tmp.newFile("score.pdf")
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Score", 1, false)
        ReaderLayoutPrefs(ApplicationProvider.getApplicationContext(), "sidebar-test").setMode(ReadingMode.HALF_PAGE)
        val vm = PdfReaderViewModel<String>(target, Pages(4), onPage = {})
        lateinit var back: OnBackPressedDispatcher
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DisposableEffect(vm) { onDispose { vm.close() } }
            StillwaterTheme(Palettes.default) {
                ReaderContent(
                    vm, "Score", ink = null, onBack = { error("Reader closed") }, layoutKey = "sidebar-test",
                    navigation = { ScoreNavigationSidebar(handleSystemBack = true) { Text("Sources") } },
                )
            }
        }
        waitForPages("2", "2")
        assertEquals(1, (vm.state.value as ReaderState.Ready).currentPage)
        val page = compose.onAllNodesWithContentDescription("Page 2")[0]
        page.assertIsDisplayed()
        val before = page.fetchSemanticsNode().boundsInRoot
        val open = compose.onNodeWithContentDescription("Open navigation sidebar")
        val close = compose.onNodeWithContentDescription("Close navigation sidebar")

        open.assertIsDisplayed().performClick()
        compose.onNodeWithText("Sources").assertIsDisplayed()
        assertEquals(before, page.fetchSemanticsNode().boundsInRoot)
        close.assertIsDisplayed().performClick()
        assertEquals(before, page.fetchSemanticsNode().boundsInRoot)
        open.performClick()
        compose.runOnIdle { back.onBackPressed() }
        open.assertIsDisplayed()
        assertEquals(before, page.fetchSemanticsNode().boundsInRoot)
        assertEquals(1, (vm.state.value as ReaderState.Ready).currentPage)

        compose.runOnIdle { vm.enterConcertMode() }
        open.assertDoesNotExist()
        close.assertDoesNotExist()
    }

    /** #97: the reader offers both formats, and MIDI goes through MusicXML when there is none yet. */
    @Test fun theMenuOffersMusicXmlAndMidi() {
        val target = OpenTarget.Pdf(Uri.fromFile(tmp.newFile("midi.pdf")).toString(), "Score", 0, false)
        val vm = PdfReaderViewModel<String>(target, Pages(1), onPage = {})
        val xml = app.stillwater.score.AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\nC D E F|").musicXml
        val linked = mutableStateOf<app.stillwater.score.LinkedScore?>(null)
        compose.setContent {
            DisposableEffect(vm) { onDispose { vm.close() } }
            StillwaterTheme(Palettes.default) {
                ReaderContent(
                    vm, "Score", ink = null, onBack = {}, layoutKey = "midi-test", linkedScore = linked.value,
                    convertScore = { _, _ -> Text("MusicXML conversion") }, exportMidi = { id, _ -> Text("Exporting $id") },
                )
            }
        }
        waitForPages("1")
        fun openMidi() {
            compose.onNodeWithContentDescription("Reader options").performClick()
            compose.onNodeWithText("Convert to MusicXML…").assertExists()
            compose.onNodeWithText("Convert to MIDI…").performClick()
        }
        openMidi()
        compose.onNodeWithText("Convert to MusicXML first").assertIsDisplayed()
        compose.onNodeWithText("Not now").performClick()
        linked.value = app.stillwater.score.LinkedScore("xml-id", xml, app.stillwater.score.MusicXmlScore.parse(xml), null)
        openMidi()
        compose.onNodeWithText("Exporting xml-id").assertExists()
    }

    /** Playing a concert (#28): the pedal on the last spread reports the edge (the next piece), never mid-piece. */
    @Test fun pedalPastTheLastPageReportsTheEdge() {
        val edges = mutableListOf<Triple<Boolean, Int, Int>>()
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", 0, false)
        val vm = PdfReaderViewModel<String>(target, Pages(3), onPage = {})
        compose.setContent {
            val ready = vm.state.collectAsStateWithLifecycle().value as? ReaderState.Ready
            DisposableEffect(vm) { vm.reopen(target); onDispose { vm.close() } }
            Box(Modifier.size(700.dp, 400.dp)) {
                if (ready != null) PagedPages(vm, ready, null, InkLayer<String>(), null, false, ReadingMode.TWO_UP, HalfDividers.None,
                    onEdge = { forward, page, count -> edges += Triple(forward, page, count) }) { _, _ -> }
            }
        }
        waitForPages("1", "2")
        press(Key.PageUp)
        assertEquals("back on page one reports the start", listOf(Triple(false, 0, 3)), edges)
        press(Key.PageDown)
        waitForPages("3")
        assertEquals(1, edges.size)
        press(Key.PageDown)
        assertEquals(Triple(true, 2, 3), edges.last())
        val run = app.stillwater.concerts.ConcertRun(1, listOf(app.stillwater.concerts.SetlistPiece("a", "A"), app.stillwater.concerts.SetlistPiece("b", "B")))
        assertEquals("b", edges.last().let { (fw, p, n) -> run.afterTurn(fw, p, n) }!!.current.fileId)
        assertEquals(null, edges.first().let { (fw, p, n) -> run.afterTurn(fw, p, n) })
    }

    @Test fun reopensOnTheSpreadHoldingTheLastPage() {
        show(5, ReadingMode.TWO_UP, last = 3)
        waitForPages("3", "4")
    }

    /** Playing along (#75): half pages follow the music down the page and on; a pedal turn ahead isn't undone. */
    @Test fun halfPagesFollowPlaybackButThePedalWins() {
        val follow = androidx.compose.runtime.mutableStateOf<FollowRequest?>(null)
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", 0, false)
        val vm = PdfReaderViewModel<String>(target, Pages(3), onPage = {})
        compose.setContent {
            val ready = vm.state.collectAsStateWithLifecycle().value as? ReaderState.Ready
            DisposableEffect(vm) { vm.reopen(target); onDispose { vm.close() } }
            Box(Modifier.size(400.dp, 700.dp)) {
                if (ready != null) PagedPages(vm, ready, null, InkLayer<String>(), null, false, ReadingMode.HALF_PAGE, HalfDividers.None, follow = follow) { _, _ -> }
            }
        }
        waitForPages("1", "1")
        follow.value = FollowRequest(0, 0.3f, jump = false, id = 1) // top of page 1: stays
        compose.waitForIdle()
        waitForPages("1", "1")
        follow.value = FollowRequest(0, 0.8f, jump = false, id = 2) // bottom of page 1: page 2's top comes in
        waitForPages("2", "1")
        press(Key.PageDown) // the musician turns on early
        waitForPages("2", "2")
        follow.value = FollowRequest(1, 0.2f, jump = false, id = 3) // the music catches up: nothing to undo
        compose.waitForIdle()
        waitForPages("2", "2")
        follow.value = FollowRequest(0, 0.2f, jump = true, id = 4) // a start chosen on the play bar: back to it
        waitForPages("1", "1")
    }

    /** Turning ahead of the music (#60): the pedal takes an early turn back at once, and it waits for the music then. */
    @Test fun anEarlyTurnIsTakenBackWithOnePedalPress() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = PlayAlongPrefs(context, "early").apply { setTurnLead(2) }
        // Two pages of four bars, repeated: the early turn goes from page 2 back to page 1.
        val bars = (0..7) + (0..7)
        val auto = AutoTurn(prefs) { BarPlace(it / 4, 0.2f) }
        val follow = androidx.compose.runtime.mutableStateOf<FollowRequest?>(null)
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", 0, false)
        val vm = PdfReaderViewModel<String>(target, Pages(4), onPage = {})
        compose.setContent {
            val ready = vm.state.collectAsStateWithLifecycle().value as? ReaderState.Ready
            DisposableEffect(vm) { vm.reopen(target); onDispose { vm.close() } }
            Box(Modifier.size(400.dp, 700.dp)) {
                if (ready != null) ScrollPages(vm, ready, null, InkLayer<String>(), null, false, follow = follow, autoTurn = auto)
            }
        }
        fun page() = (vm.state.value as? ReaderState.Ready)?.currentPage
        fun play(i: Int) {
            val order = app.stillwater.score.PlayedBars(bars, i)
            val from = bars.getOrNull(i - 1)
            compose.runOnIdle {
                auto.order = order
                follow.value = FollowRequest(bars[i] / 4, 0.2f, from != null && bars[i] < from, i + 1, order, from)
            }
            compose.waitForIdle()
        }
        fun waitFor(p: Int) = compose.waitUntil("page ${p + 1}", 30_000) { page() == p }
        waitFor(0)
        play(0); play(1)
        waitFor(0)
        play(2)
        waitFor(1)
        assertEquals("an automatic turn isn't one by hand", false, auto.paused)
        for (i in 3..5) play(i)
        waitFor(1)
        play(6) // two bars before the repeat
        waitFor(0)
        press(Key.PageUp)
        waitFor(1)
        assertEquals(false, auto.paused)
        play(7)
        waitFor(1)
        play(8)
        waitFor(0)
        // Turning on to where the music isn't pauses, until it gets there.
        press(Key.PageDown)
        press(Key.PageDown)
        waitFor(2)
        assertEquals(true, auto.paused)
        play(10)
        waitFor(2)
    }
}
