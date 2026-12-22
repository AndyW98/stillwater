package app.stillwater.ui.reader

import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The order pages come in with repeats, D.S., D.C. and coda. Page numbers in the expectations are 1-based. */
class JumpNavigatorTest {
    private fun link(kind: JumpKind, from: Int, to: Int, fromY: Float = 0.8f, toY: Float = 0.1f) =
        JumpLink("$kind-$from-$to-$fromY", kind, JumpSpot(from - 1, 0.5f, fromY), JumpSpot(to - 1, 0.5f, toY))

    /** Presses the pedal until it stops moving, and returns the pages shown. */
    private fun play(nav: JumpNavigator, seq: PageSequencer, start: Int = 0, turn: PageTurn = PageTurn.NEXT, max: Int = 40): List<Int> {
        val steps = mutableListOf(start)
        repeat(max) {
            val step = steps.last()
            val next = nav.turn(seq, step, turn)?.let { seq.stepFor(it.page) } ?: seq.turn(step, turn)
            if (next == step) return steps
            steps += next
        }
        error("Never ends: $steps")
    }

    private fun scroll(pages: Int) = PageSequencer(pages, ReadingMode.SCROLL)
    private fun pages(steps: List<Int>) = steps.map { it + 1 }
    private fun nav(vararg links: JumpLink) = JumpNavigator().apply { show(links.toList()) }

    @Test fun `without links pages turn as before`() {
        assertEquals(listOf(1, 2, 3), pages(play(nav(), scroll(3))))
    }

    @Test fun `a repeat is taken once, then the music goes on`() {
        assertEquals(listOf(1, 2, 3, 2, 3, 4), pages(play(nav(link(JumpKind.REPEAT, 3, 2)), scroll(4))))
    }

    @Test fun `a link on the last page jumps before the end`() {
        assertEquals(listOf(1, 2, 1, 2), pages(play(nav(link(JumpKind.DA_CAPO, 2, 1)), scroll(2))))
    }

    @Test fun `to coda waits for the D S`() {
        val nav = nav(link(JumpKind.DAL_SEGNO, 4, 2), link(JumpKind.TO_CODA, 3, 5))
        assertEquals(listOf(1, 2, 3, 4, 2, 3, 5, 6), pages(play(nav, scroll(6))))
    }

    @Test fun `a plain repeat doesn't make the coda due`() {
        val nav = nav(link(JumpKind.REPEAT, 2, 1), link(JumpKind.TO_CODA, 2, 4))
        assertEquals(listOf(1, 2, 1, 2, 3, 4), pages(play(nav, scroll(4))))
    }

    @Test fun `two links on a page are followed top to bottom`() {
        val nav = nav(link(JumpKind.DAL_SEGNO, 3, 1, fromY = 0.9f), link(JumpKind.REPEAT, 3, 2, fromY = 0.3f))
        assertEquals(listOf(1, 2, 3, 2, 3, 1, 2, 3, 4), pages(play(nav, scroll(4))))
    }

    @Test fun `turning back walks the same way in reverse and the jumps are due again`() {
        val nav = nav(link(JumpKind.DAL_SEGNO, 4, 2), link(JumpKind.TO_CODA, 3, 5))
        val there = play(nav, scroll(6))
        assertEquals(there.reversed(), play(nav, scroll(6), start = 5, turn = PageTurn.PREVIOUS))
        assertEquals(JumpRun(), nav.run.value)
        assertEquals(there, play(nav, scroll(6)))
    }

    @Test fun `half pages finish the half with the link first`() {
        val seq = PageSequencer(3, ReadingMode.HALF_PAGE)
        // Link at the bottom of page 2: its top half is replaced as usual, then it jumps.
        assertEquals(listOf(0, 1, 2, 3, 0, 1, 2, 3, 4), play(nav(link(JumpKind.REPEAT, 2, 1, fromY = 0.8f)), seq))
        // Link in the top half: straight away.
        assertEquals(listOf(0, 1, 2, 0, 1, 2, 3, 4), play(nav(link(JumpKind.REPEAT, 2, 1, fromY = 0.3f)), seq))
        // The last page is never replaced, so either half jumps from it.
        assertEquals(listOf(0, 1, 2, 3, 4, 0, 1, 2, 3, 4), play(nav(link(JumpKind.DA_CAPO, 3, 1, fromY = 0.8f)), seq))
    }

    @Test fun `half pages use the page's own divider`() {
        val seq = PageSequencer(3, ReadingMode.HALF_PAGE)
        val links = listOf(link(JumpKind.REPEAT, 2, 1, fromY = 0.6f))
        assertNull(JumpRun().forward(seq, 2, links).to)
        assertEquals(0, JumpRun().forward(seq, 2, links, HalfDividers.None.with(1, 0.7f)).to?.page)
    }

    @Test fun `with both pages on screen a jump between them needs no turn but still counts`() {
        val seq = PageSequencer(8, ReadingMode.TWO_UP)
        // D.S. from 4 to 3 (one spread), then coda from 3 to 7.
        val nav = nav(link(JumpKind.DAL_SEGNO, 4, 3), link(JumpKind.TO_CODA, 3, 7))
        assertEquals(listOf(0, 1, 3), play(nav, seq))
        assertEquals(listOf(3, 1, 0), play(nav, seq, start = 3, turn = PageTurn.PREVIOUS))
        assertEquals(JumpRun(), nav.run.value)
    }

    @Test fun `a tapped link jumps even when it isn't due, and back returns`() {
        val coda = link(JumpKind.TO_CODA, 2, 4)
        val nav = nav(coda)
        assertEquals(3, nav.take(coda).page)
        assertEquals(coda, nav.landed.value)
        assertEquals(1, nav.undo()?.page)
        assertNull(nav.landed.value)
        assertEquals(JumpRun(), nav.run.value)
        assertNull(nav.undo())
    }

    @Test fun `scrolling back to page one by hand starts again, turning there doesn't`() {
        val nav = nav(link(JumpKind.REPEAT, 3, 1))
        nav.scrolledTo(2)
        nav.turn(scroll(4), 2, PageTurn.NEXT)
        nav.scrolledTo(0) // where the jump went
        assertEquals(1, nav.run.value.taken.size)
        assertEquals("still on the page it landed on", 0, nav.landed.value?.to?.page)
        nav.scrolledTo(1)
        assertNull(nav.landed.value)
        nav.placedAt(0) // a pedal turn back
        nav.scrolledTo(0)
        assertEquals(1, nav.run.value.taken.size)
        nav.scrolledTo(1)
        nav.scrolledTo(0)
        assertEquals(JumpRun(), nav.run.value)
    }

    @Test fun `removing a link that was taken forgets it`() {
        val repeat = link(JumpKind.REPEAT, 2, 1)
        val nav = nav(repeat)
        nav.take(repeat)
        nav.show(emptyList())
        assertEquals(JumpRun(), nav.run.value)
        assertNull(nav.landed.value)
    }

    @Test fun `placing takes two taps on different pages`() {
        val start = JumpSpot(3, 0.5f, 0.5f)
        val (first, none) = JumpEditor().choose(JumpKind.DAL_SEGNO).tap(start) { "id" }
        assertNull(none)
        val (same, still) = first.tap(JumpSpot(3, 0.1f, 0.1f)) { "id" }
        assertNull(still)
        assertEquals(true, same.samePage)
        val target = JumpSpot(1, 0.2f, 0.3f)
        val (done, link) = same.tap(target) { "id" }
        assertEquals(JumpLink("id", JumpKind.DAL_SEGNO, start, target), link)
        assertEquals(JumpEditor(), done)
    }

    @Test fun `without a kind chosen a tap places nothing`() {
        assertEquals(JumpEditor() to null, JumpEditor(selectedId = "x").tap(JumpSpot(0, 0f, 0f)) { "id" })
    }
}
