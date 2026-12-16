package app.stillwater.concerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProgrammeDragTest {
    private fun piece(id: String, ordered: Boolean = true) = ConcertPiece(id, id.uppercase(), ordered)

    // Rows 100px high, the divider 200px: a, b, c | divider | u, v.
    private val items = ProgrammeOrder.items(
        listOf(piece("a"), piece("b"), piece("c"), piece("u", false), piece("v", false)),
    )
    private fun layout(list: List<ProgrammeItem>): List<DragRow> {
        var y = 0
        return list.mapIndexed { i, it ->
            val h = if (it == ProgrammeItem.Divider) 200 else 100
            DragRow(it.key, i, y, h).also { y += h }
        }
    }

    private fun keys(l: List<ProgrammeItem>) = l.map { it.key }

    @Test fun `no crossing changes nothing`() {
        assertNull(ProgrammeDrag.step(items, "b", layout(items), 20f))
    }

    @Test fun `dragging down past the next row swaps and keeps the row under the finger`() {
        val s = ProgrammeDrag.step(items, "a", layout(items), 100f)!!
        assertEquals(listOf("b", "a", "c", "divider", "u", "v"), keys(s.items))
        // a was at 0 + 100 = 100 on screen; it is now laid out at 100, so no extra offset remains.
        assertEquals(0f, s.dragOffset, 0.001f)
    }

    @Test fun `dragging up past the previous row swaps`() {
        val s = ProgrammeDrag.step(items, "c", layout(items), -60f)!!
        assertEquals(listOf("a", "c", "b", "divider", "u", "v"), keys(s.items))
        assertEquals("c was at 200 - 60 on screen; it is laid out at 100 now", 40f, s.dragOffset, 0.001f)
    }

    @Test fun `first item can only move down and last item only up`() {
        assertNull(ProgrammeDrag.step(items, "a", layout(items), -80f))
        assertNull(ProgrammeDrag.step(items, "v", layout(items), 80f))
        assertNotNull(ProgrammeDrag.step(items, "v", layout(items), -80f))
    }

    @Test fun `an unordered piece dragged up across the divider joins the performance order`() {
        // u is laid out at 500; centre at 550-120=430 is inside c (200..300)? use -270 -> centre 280.
        val s = ProgrammeDrag.step(items, "u", layout(items), -270f)!!
        assertEquals(listOf("a", "b", "u", "c", "divider", "v"), keys(s.items))
        assertEquals(listOf("a", "b", "u", "c") to listOf("v"), ProgrammeOrder.split(s.items))
    }

    @Test fun `dropping on the divider moves the piece next to it, across sections`() {
        // u centre over the divider (300..500): offset -150 -> centre 400.
        val up = ProgrammeDrag.step(items, "u", layout(items), -150f)!!
        assertEquals(listOf("a", "b", "c", "u", "divider", "v"), keys(up.items))
        // c dragged down onto the divider.
        val down = ProgrammeDrag.step(items, "c", layout(items), 200f)!!
        assertEquals(listOf("a", "b", "divider", "c", "u", "v"), keys(down.items))
        assertEquals(listOf("a", "b") to listOf("c", "u", "v"), ProgrammeOrder.split(down.items))
    }

    @Test fun `the divider is never dragged`() {
        assertNull(ProgrammeDrag.step(items, "divider", layout(items), 400f))
    }

    @Test fun `a stale layout is ignored so the offset only accumulates`() {
        val first = ProgrammeDrag.step(items, "a", layout(items), 100f)!!
        // The same old layout again, now that the list has already changed: no second swap.
        assertNull(ProgrammeDrag.step(first.items, "a", layout(items), first.dragOffset + 100f))
        // Once the layout catches up, the next crossing is decided from it.
        val fresh = ProgrammeDrag.step(first.items, "a", layout(first.items), 100f)!!
        assertEquals(listOf("b", "c", "a", "divider", "u", "v"), keys(fresh.items))
    }

    @Test fun `a dragged row that is not laid out yet is ignored`() {
        assertNull(ProgrammeDrag.step(items, "a", layout(items).filter { it.key != "a" }, 100f))
        assertNull(ProgrammeDrag.step(items, "missing", layout(items), 100f))
    }

    @Test fun `edge scroll speeds up toward the edge and stops when the list cannot scroll`() {
        fun s(c: Float, back: Boolean = true, fwd: Boolean = true) = ProgrammeDrag.edgeScroll(c, 0f, 1000f, 100f, 10f, back, fwd)
        assertEquals(0f, s(500f), 0f)
        assertEquals(-5f, s(50f), 0.001f)
        assertEquals(-10f, s(-20f), 0.001f)
        assertEquals(5f, s(950f), 0.001f)
        assertEquals(0f, s(50f, back = false), 0f)
        assertEquals(0f, s(950f, fwd = false), 0f)
    }
}
