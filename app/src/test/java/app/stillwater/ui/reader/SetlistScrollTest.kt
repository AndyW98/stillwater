package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.stillwater.concerts.ConcertRun
import app.stillwater.concerts.SetlistPages
import app.stillwater.concerts.SetlistPiece
import app.stillwater.concerts.SetlistStretch
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * A concert's PDF pieces as one scroll (#93), through the real readers with a fake [PdfPages] (Robolectric can't run
 * the real PdfRenderer). Real rendering, ink and pedal hardware need a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp")
@OptIn(ExperimentalTestApi::class)
class SetlistScrollTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    /** A score of [count] pages that records which of its own pages were rendered. */
    private class Pages(private val count: Int, private val openDelayMs: Long = 0) : PdfPages {
        val rendered: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        override fun open(fd: ParcelFileDescriptor): PdfDoc {
            Thread.sleep(openDelayMs) // a slow document, still opening when its pages are first shown
            return object : PdfDoc {
                override val pageCount = count
                override fun renderPage(index: Int, maxEdge: Int): Bitmap {
                    rendered += index
                    return Bitmap.createBitmap(maxEdge * 3 / 4, maxEdge, Bitmap.Config.ARGB_8888)
                }
                override fun pageText(index: Int): String? = null
                override fun close() = fd.close()
            }
        }
    }

    private val run = ConcertRun(
        1, listOf(SetlistPiece("a", "Allegro"), SetlistPiece("b", "Bourrée"), SetlistPiece("x", "Xylo", musicXml = true)),
    )
    private var pages = listOf(Pages(2), Pages(3))
    private val saved = Collections.synchronizedList(mutableListOf<Int>())
    private val played = mutableListOf<ConcertRun>()
    private var ended = 0

    private fun show(at: Int = 0, lastPages: List<Int> = listOf(1, 2)): List<PdfReaderViewModel<String>> {
        val vms = pages.mapIndexed { i, p ->
            val f = tmp.newFile("piece$i.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
            val target = OpenTarget.Pdf(Uri.fromFile(f).toString(), run.pieces[i].title, lastPages[i], false)
            target to PdfReaderViewModel<String>(target, p, onPage = { saved += it })
        }
        val stretch = SetlistStretch(run.copy(index = at), 0..1, SetlistPages(listOf(2, 3)))
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                vms.forEach { (target, vm) ->
                    DisposableEffect(vm) {
                        vm.reopen(target)
                        vm.enterConcertMode()
                        onDispose { vm.close() }
                    }
                }
                Box(Modifier.size(400.dp, 700.dp)) {
                    SetlistScrollPages(vms.map { it.second }, stretch, play = { played += it }, onEnd = { ended++ })
                }
            }
        }
        compose.waitForIdle()
        return vms.map { it.second }
    }

    /** Every page label on screen, for a failure message. */
    private fun labels(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.ContentDescription] }

    private fun waitFor(label: String) {
        try {
            compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Waited for \"$label\"; on screen: ${labels()}; played=$played", e)
        }
        compose.onNodeWithContentDescription(label).assertIsDisplayed()
    }

    /** Keys go to the focused node: wait until the reader has taken focus, or a press could go nowhere. */
    private fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.waitUntil(30_000) {
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun gone(label: String) =
        compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isEmpty() }

    @Test fun pedalRunsFromTheLastPageOfOnePieceIntoPageOneOfTheNextAndBack() {
        show()
        waitFor("Allegro, page 1")
        press(Key.PageDown)
        waitFor("Allegro, page 2")
        press(Key.PageDown)
        waitFor("Bourrée, page 1")
        gone("Allegro, page 1")
        press(Key.PageUp)
        waitFor("Allegro, page 2")
        assertTrue("nothing played on its own inside the scroll", played.isEmpty())
    }

    @Test fun eachPageComesFromItsOwnScoreAtItsOwnPageNumber() {
        show()
        press(Key.PageDown, times = 4) // Allegro 2, Bourrée 1, 2, 3
        waitFor("Bourrée, page 3")
        assertTrue("Allegro only has pages 0 and 1: ${pages[0].rendered}", pages[0].rendered.all { it in 0..1 })
        assertTrue("Bourrée's pages are its own 0..2: ${pages[1].rendered}", pages[1].rendered.toSet().containsAll(listOf(0, 1, 2)))
        assertTrue(pages[1].rendered.all { it in 0..2 })
    }

    @Test fun forwardOnTheLastPagePlaysTheMusicXmlPieceAfterTheScroll() {
        show()
        press(Key.PageDown, times = 4)
        waitFor("Bourrée, page 3")
        assertTrue(played.isEmpty())
        press(Key.PageDown)
        assertEquals(listOf(2), played.map { it.index })
    }

    @Test fun backOnTheFirstPageStaysAndStartsAtTheOpenedPiecePageOne() {
        show(at = 1)
        waitFor("Bourrée, page 1")
        press(Key.PageUp)
        waitFor("Allegro, page 2")
        press(Key.PageUp, times = 2)
        waitFor("Allegro, page 1")
        assertTrue(played.isEmpty())
    }

    @Test fun aPiecesRepeatIsFollowedInsideTheConcertScroll() {
        val vms = show()
        val repeat = JumpLink("r", JumpKind.REPEAT, JumpSpot(1, 0.5f, 0.8f), JumpSpot(0, 0.5f, 0.1f))
        compose.runOnIdle { vms.forEach { it.jumps.show(listOf(repeat)) } }
        press(Key.PageDown, times = 3) // Allegro 2, back to Allegro 1, Allegro 2
        waitFor("Allegro, page 2")
        press(Key.PageDown, times = 2) // on into Bourrée, whose own repeat is still due
        waitFor("Bourrée, page 2")
        press(Key.PageDown)
        waitFor("Bourrée, page 1")
        press(Key.PageUp) // back over the repeat, not into Allegro
        waitFor("Bourrée, page 2")
        press(Key.PageUp, times = 2)
        waitFor("Allegro, page 2")
    }

    @Test fun concertTurnsAreNotSavedAsThePracticePosition() {
        val vms = show()
        press(Key.PageDown, times = 3)
        waitFor("Bourrée, page 2")
        compose.runOnIdle { vms.forEach { it.close() } }
        compose.waitForIdle()
        assertTrue("saved $saved", saved.isEmpty())
    }

    @Test fun summonedControlsNameTheScrolledPieceAndJumpToTheNext() {
        show()
        waitFor("Allegro, page 1")
        compose.onNode(SemanticsMatcher("shows controls") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show controls" })
            .performClick()
        compose.onNodeWithText("1 / 3 · Next: Bourrée").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next piece").performClick()
        waitFor("Bourrée, page 1")
        gone("Allegro, page 1")
        compose.onNodeWithContentDescription("End concert").performClick()
        compose.runOnIdle { assertEquals(1, ended) }
    }

    @Test fun aPieceStillOpeningShowsItsPagesOnceItOpensInsteadOfFailing() {
        pages = listOf(Pages(2), Pages(3, openDelayMs = 500))
        show(at = 1)
        waitFor("Bourrée, page 1")
        assertTrue("no page failed: ${labels()}", labels().none { it.startsWith("Couldn't show") })
    }
}
