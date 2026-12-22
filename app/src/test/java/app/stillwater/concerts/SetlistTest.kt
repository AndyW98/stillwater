package app.stillwater.concerts

import app.stillwater.core.model.ContentRole
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SetlistTest {
    private fun piece(id: String, ordered: Boolean = true, status: IngestStatus = IngestStatus.READY, mime: String? = "application/pdf") =
        ConcertPiece(id, "Title $id", ordered, status = status, mimeType = mime)

    @Test fun `upcoming and past split around today, undated counts as upcoming`() {
        val today = LocalDate.of(2026, 12, 2)
        val list = listOf(
            Concert(1, "Last week", LocalDate.of(2026, 11, 25)),
            Concert(2, "Undated"),
            Concert(3, "Today", today),
            Concert(4, "Next year", LocalDate.of(2027, 1, 10)),
            Concert(5, "Long ago", LocalDate.of(2025, 6, 1)),
            Concert(6, "Christmas", LocalDate.of(2026, 12, 24)),
        )
        val s = ConcertSchedule.split(list, today)
        assertEquals(listOf("Today", "Christmas", "Next year", "Undated"), s.upcoming.map { it.name })
        assertEquals(listOf("Last week", "Long ago"), s.past.map { it.name })
        assertEquals("the same concerts tomorrow", listOf("Today", "Last week", "Long ago"),
            ConcertSchedule.split(list, today.plusDays(1)).past.map { it.name })
    }

    @Test fun `a run plays the performance order only, of files that are ready`() {
        val run = ConcertRun.start(7, listOf(piece("a"), piece("b", status = IngestStatus.ACQUIRING), piece("c"), piece("u", ordered = false)))!!
        assertEquals(listOf("a", "c"), run.pieces.map { it.fileId })
        assertNull("nothing in the order: nothing to start", ConcertRun.start(7, listOf(piece("u", ordered = false))))
        val xml = ConcertRun.start(1, listOf(piece("x", mime = app.stillwater.score.MusicXml.MIME)))!!
        assertTrue("MusicXML opens in the score viewer", xml.current.musicXml)
    }

    @Test fun `a mixed run keeps the concert's order, and only PDFs share a scroll`() {
        val midi = ConcertPiece("m", "Click", true, kind = FileKind.MIDI, mimeType = "audio/midi")
        val run = ConcertRun.start(1, listOf(piece("a"), piece("b"), midi, piece("x", mime = app.stillwater.score.MusicXml.MIME), piece("c")))!!
        assertEquals(listOf("a", "b", "m", "x", "c"), run.pieces.map { it.fileId })
        assertEquals(listOf(false, false, true, false, false), run.pieces.map { it.midi })
        assertEquals(listOf(true, true, false, false, true), run.pieces.map { it.paged })
        assertEquals("the scroll ends before the MIDI", 0..1, run.stretch { run.pieces[it].paged })
        assertEquals("x", run.copy(index = 2).afterTurn(forward = true, page = 0, pageCount = 1)!!.current.fileId)
        assertNull("back stays on the MIDI", run.copy(index = 2).afterTurn(forward = false, page = 0, pageCount = 1))
    }

    @Test fun `next and previous piece stop at the ends`() {
        val run = ConcertRun(1, listOf(SetlistPiece("a", "A"), SetlistPiece("b", "B"), SetlistPiece("c", "C")))
        assertFalse(run.hasPrevious)
        assertNull(run.previous())
        val second = run.next()!!
        assertEquals("b", second.current.fileId)
        assertEquals("2 / 3 · Next: C", second.label)
        val last = second.next()!!
        assertEquals("3 / 3 · Last piece", last.label)
        assertNull(last.next())
        assertEquals("a", second.previous()!!.current.fileId)
    }

    @Test fun `the pedal past the last page goes to the next piece, never back past page one`() {
        val run = ConcertRun(1, listOf(SetlistPiece("a", "A"), SetlistPiece("b", "B")))
        assertNull("an ordinary turn", run.afterTurn(forward = true, page = 2, pageCount = 4))
        assertEquals("b", run.afterTurn(forward = true, page = 3, pageCount = 4)!!.current.fileId)
        assertNull("back on page one stays in the piece", run.next()!!.afterTurn(forward = false, page = 0, pageCount = 4))
        assertNull("after the last piece there's nowhere to go", run.next()!!.afterTurn(forward = true, page = 3, pageCount = 4))
        assertEquals("a one-page piece", "b", run.afterTurn(forward = true, page = 0, pageCount = 1)!!.current.fileId)
    }

    @Test fun `programme editing - drag across the divider changes the section`() {
        val pieces = listOf(piece("a"), piece("b"), piece("u", ordered = false))
        val items = ProgrammeOrder.items(pieces)
        assertEquals(listOf("a", "b", "divider", "u"), items.map { it.key })
        // Drag u above the divider, between a and b.
        val moved = ProgrammeOrder.move(items, from = 3, to = 1)
        assertEquals(listOf("a", "u", "b") to emptyList<String>(), ProgrammeOrder.split(moved))
        assertEquals("out of range changes nothing", items, ProgrammeOrder.move(items, 0, 9))
        // Drag a below the divider.
        assertEquals(listOf("b") to listOf("a", "u"), ProgrammeOrder.split(ProgrammeOrder.move(items, 0, 2)))
    }

    @Test fun `programme editing - menu moves between sections`() {
        val items = ProgrammeOrder.items(listOf(piece("a"), piece("u", ordered = false), piece("v", ordered = false)))
        assertEquals(listOf("a", "v") to listOf("u"), ProgrammeOrder.split(ProgrammeOrder.toSection(items, "v", ordered = true)))
        assertEquals(emptyList<String>() to listOf("a", "u", "v"), ProgrammeOrder.split(ProgrammeOrder.toSection(items, "a", ordered = false)))
        assertEquals(items, ProgrammeOrder.toSection(items, "missing", ordered = true))
    }

    @Test fun `PDFs that may be sheet music, MusicXML and MIDI can be added to a concert`() {
        assertTrue(ConcertEligibility.canAdd(FileKind.PDF, "application/pdf", null))
        assertTrue(ConcertEligibility.canAdd(FileKind.PDF, "application/pdf", ContentRole.SHEET_MUSIC))
        assertFalse(ConcertEligibility.canAdd(FileKind.PDF, "application/pdf", ContentRole.BOOK))
        assertTrue(ConcertEligibility.canAdd(FileKind.OTHER, app.stillwater.score.MusicXml.MIME, null))
        assertTrue(ConcertEligibility.canAdd(FileKind.MIDI, "audio/midi", null))
        assertFalse(ConcertEligibility.canAdd(FileKind.VIDEO, "video/mp4", null))
        assertFalse("sound, not notes", ConcertEligibility.canAdd(FileKind.VIDEO, "audio/mp4", null))
    }
}
