package app.stillwater.ui.concerts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.down
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import app.stillwater.concerts.ConcertPiece
import app.stillwater.concerts.ProgrammeItem
import app.stillwater.concerts.ProgrammeOrder
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Drives the programme editor's long-press drag handle with real touch events (#118). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w800dp-h1000dp-mdpi")
class ProgrammeListDragTest {
    @get:Rule val compose = createComposeRule()
    private val arranged = mutableListOf<List<ProgrammeItem>>()

    private fun piece(id: String, ordered: Boolean = true) = ConcertPiece(id, id.uppercase(), ordered)

    private fun show(vararg pieces: ConcertPiece) = compose.setContent {
        StillwaterTheme(Palettes.default) {
            Box(Modifier.fillMaxSize()) {
                ProgrammeList(
                    items = ProgrammeOrder.items(pieces.toList()),
                    onArrange = { arranged += it }, onMove = { _, _ -> }, onRemove = {},
                )
            }
        }
    }

    private fun drag(title: String, dy: Float, steps: Int = 12) {
        compose.onNodeWithContentDescription("Reorder $title: long-press and drag").performTouchInput {
            down(center)
            advanceEventTime(1_000) // past the long-press timeout
            repeat(steps) { moveBy(Offset(0f, dy / steps)) }
            up()
        }
        compose.waitForIdle()
    }

    @Test fun `dragging a piece down past the next one reorders the performance order`() {
        show(piece("a"), piece("b"), piece("c"))
        drag("A", dy = 90f)
        assertEquals(1, arranged.size)
        assertEquals(listOf("b", "a", "c") to emptyList<String>(), ProgrammeOrder.split(arranged.single()))
    }

    @Test fun `dragging an unordered piece above the divider adds it to the performance order`() {
        show(piece("a"), piece("b"), piece("u", ordered = false))
        drag("U", dy = -110f)
        assertEquals(1, arranged.size)
        val (ordered, unordered) = ProgrammeOrder.split(arranged.single())
        assertTrue("u joined the performance order: $ordered", "u" in ordered)
        assertEquals(3, ordered.size)
        assertTrue(unordered.isEmpty())
    }

    @Test fun `a quick drag lands where the finger stops, even past several rows`() {
        show(piece("a"), piece("b"), piece("u", ordered = false))
        val from = compose.onNodeWithContentDescription("Reorder U: long-press and drag").getBoundsInRoot()
        val to = compose.onNodeWithContentDescription("Reorder A: long-press and drag").getBoundsInRoot()
        val dy = with(compose.density) { (to.top - from.top).toPx() }
        // Few, large moves: several swaps are due before the list has laid out again.
        drag("U", dy = dy, steps = 3)
        assertEquals(1, arranged.size)
        assertEquals(listOf("u", "a", "b") to emptyList<String>(), ProgrammeOrder.split(arranged.single()))
    }
}
