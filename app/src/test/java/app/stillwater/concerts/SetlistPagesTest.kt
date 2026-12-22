package app.stillwater.concerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetlistPagesTest {
    private val pages = SetlistPages(listOf(3, 1, 4))

    @Test fun `global pages run through every piece in order with none skipped or repeated`() {
        assertEquals(8, pages.pageCount)
        val all = (0 until pages.pageCount).map { pages.pieceAt(it) }
        assertEquals(
            listOf(PiecePage(0, 0), PiecePage(0, 1), PiecePage(0, 2), PiecePage(1, 0), PiecePage(2, 0), PiecePage(2, 1), PiecePage(2, 2), PiecePage(2, 3)),
            all,
        )
        all.forEachIndexed { g, p -> assertEquals("round trip of $p", g, pages.indexOf(p.piece, p.page)) }
    }

    @Test fun `each piece starts at its page one and ends at its last page`() {
        assertEquals(listOf(0, 3, 4), (0..2).map(pages::firstPage))
        assertEquals(listOf(2, 3, 7), (0..2).map(pages::lastPage))
    }

    @Test fun `out of range indices clamp to the sequence and the piece`() {
        assertEquals(PiecePage(0, 0), pages.pieceAt(-5))
        assertEquals(PiecePage(2, 3), pages.pieceAt(99))
        assertEquals(2, pages.indexOf(0, 10))
        assertEquals(4, pages.indexOf(2, -1))
    }

    @Test fun `turns cross piece boundaries both ways and stop at the ends`() {
        assertEquals("last page of one piece to page one of the next", 3, pages.turn(2, forward = true))
        assertEquals("page one back to the previous piece's last page", 2, pages.turn(3, forward = false))
        assertEquals("a one-page piece in between", 4, pages.turn(3, forward = true))
        assertNull(pages.turn(7, forward = true))
        assertNull(pages.turn(0, forward = false))
    }

    @Test(expected = IllegalArgumentException::class) fun `a piece without pages is refused`() {
        SetlistPages(listOf(2, 0))
    }

    private val pieces = listOf(
        SetlistPiece("a", "A"), SetlistPiece("x", "X", musicXml = true), SetlistPiece("b", "B"),
        SetlistPiece("c", "C"), SetlistPiece("d", "D"), SetlistPiece("y", "Y", musicXml = true),
    )

    @Test fun `a stretch runs both ways from the current piece up to the first piece that can't join`() {
        val pdf = { i: Int -> !pieces[i].musicXml }
        assertEquals(2..4, ConcertRun(1, pieces, 3).stretch(pdf))
        assertEquals(2..4, ConcertRun(1, pieces, 2).stretch(pdf))
        assertEquals(0..0, ConcertRun(1, pieces, 0).stretch(pdf))
        assertEquals("a piece that can't join stands alone", 1..1, ConcertRun(1, pieces, 1).stretch(pdf))
        assertEquals(0..5, ConcertRun(1, pieces, 4).stretch { true })
    }

    private fun stretch(at: Int) = SetlistStretch(ConcertRun(1, pieces, at), 2..4, SetlistPages(listOf(2, 3, 1)))

    @Test fun `the stretch starts on page one of the piece it was opened at`() {
        assertEquals(0, stretch(2).startPage)
        assertEquals(2, stretch(3).startPage)
        assertEquals(5, stretch(4).startPage)
    }

    @Test fun `the run follows the page in view`() {
        val s = stretch(2)
        assertEquals(listOf(2, 2, 3, 3, 3, 4), (0..5).map { s.runAt(it).index })
        assertEquals("3 / 6 · Next: C", s.runAt(1).label)
        assertEquals("4 / 6 · Next: D", s.runAt(2).label)
    }

    @Test fun `previous and next scroll within the stretch and open pieces beyond it on their own`() {
        val s = stretch(3)
        assertEquals(SetlistMove.Scroll(0), s.previous(3))
        assertEquals(SetlistMove.Scroll(5), s.next(3))
        assertEquals(SetlistMove.Play(ConcertRun(1, pieces, 1)), s.previous(0))
        assertEquals(SetlistMove.Play(ConcertRun(1, pieces, 5)), s.next(5))
    }

    @Test fun `any piece can be gone to, scrolling within the stretch and opening the others`() {
        val s = stretch(3)
        assertEquals(SetlistMove.Scroll(0), s.to(2))
        assertEquals(SetlistMove.Scroll(5), s.to(4))
        assertEquals(SetlistMove.Play(ConcertRun(1, pieces, 0)), s.to(0))
        assertEquals(SetlistMove.Play(ConcertRun(1, pieces, 5)), s.to(5))
        assertNull(s.to(-1))
        assertNull(s.to(6))
    }

    @Test fun `forward past the end plays the next piece, back at the start stays`() {
        val s = stretch(2)
        assertEquals(SetlistMove.Play(ConcertRun(1, pieces, 5)), s.edgeTurn(forward = true))
        assertNull(s.edgeTurn(forward = false))
        val end = SetlistStretch(ConcertRun(1, pieces.take(5), 2), 2..4, SetlistPages(listOf(2, 3, 1)))
        assertNull("the last piece of the concert", end.edgeTurn(forward = true))
        assertNull(end.next(5))
        val first = SetlistStretch(ConcertRun(1, pieces.drop(2), 0), 0..2, SetlistPages(listOf(2, 3, 1)))
        assertNull("the first piece of the concert", first.previous(1))
    }
}
