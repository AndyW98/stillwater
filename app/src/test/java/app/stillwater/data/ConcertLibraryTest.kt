package app.stillwater.data

import app.stillwater.concerts.ConcertLibrary
import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConcertLibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var concerts: ConcertLibrary

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"))
        concerts = ConcertLibrary(t.db.concerts()) { 42L }
    }
    @After fun tearDown() = t.close()

    private suspend fun score(name: String) = t.add(IngestRequest.Link("https://h/$name.pdf", title = name))
    private suspend fun order(id: Long) = concerts.piecesNow(id).filter { it.ordered }.map { it.fileId }
    private suspend fun unordered(id: Long) = concerts.piecesNow(id).filter { !it.ordered }.map { it.fileId }

    @Test fun `create, edit and delete a concert, blank names are refused`() = runTest {
        assertNull(concerts.create("   "))
        val id = concerts.create("  Winter   concert ", LocalDate.of(2026, 12, 20), venue = " Hall ", notes = " ")!!
        val c = concerts.concerts().first().single()
        assertEquals("Winter concert", c.name)
        assertEquals(LocalDate.of(2026, 12, 20), c.date)
        assertEquals("Hall", c.venue)
        assertNull("blank notes are no notes", c.notes)
        assertFalse(concerts.update(id, " ", null, null, null))
        assertTrue(concerts.update(id, "Spring", null, "Church", "Tuxedo"))
        val edited = concerts.concert(id).first()!!
        assertEquals("Spring", edited.name); assertNull(edited.date); assertEquals("Tuxedo", edited.notes)
        concerts.delete(id)
        assertTrue(concerts.concerts().first().isEmpty())
    }

    @Test fun `a MIDI file is a piece like any other, also one added before MIDI had its own kind`() = runTest {
        val pdf = score("A")
        val midi = t.add(IngestRequest.Link("https://h/click.mid", title = "Click"))
        val old = t.add(IngestRequest.Link("https://h/old.mid", title = "Old"))
        t.db.openHelper.writableDatabase.execSQL("UPDATE local_files SET kind = 'OTHER' WHERE id = ?", arrayOf<Any>(old))
        val id = concerts.create("Gala")!!
        concerts.add(id, listOf(midi, pdf, old), ordered = true)
        assertEquals(listOf(midi, pdf, old), order(id))
        assertEquals(listOf(true, false, true), concerts.piecesNow(id).map { it.isMidi })
        assertEquals(listOf(true, false, true), concerts.pieces(id).first().map { it.isMidi })
        concerts.arrange(id, ordered = listOf(pdf, old, midi), unordered = emptyList())
        assertEquals(listOf(pdf, old, midi), order(id))
    }

    @Test fun `pieces keep their order, and adding a score again never duplicates it`() = runTest {
        val a = score("A"); val b = score("B"); val c = score("C")
        val id = concerts.create("Gala")!!
        concerts.add(id, listOf(b, a), ordered = true)
        concerts.add(id, listOf(a, c), ordered = true) // a is already in: stays where it is
        assertEquals(listOf(b, a, c), order(id))
        assertEquals(3, concerts.concerts().first().single().pieceCount)
        assertEquals("one library row per file: nothing was copied", 3, t.db.localFiles().allIds().size)
        assertEquals(listOf("B", "A", "C"), concerts.pieces(id).first().map { it.title })
    }

    @Test fun `add to concert puts scores in Unordered, and a score can be in several concerts`() = runTest {
        val a = score("A"); val b = score("B")
        val gala = concerts.create("Gala")!!
        val recital = concerts.create("Recital")!!
        concerts.setMembership(gala, listOf(a, b), on = true)
        concerts.setMembership(recital, listOf(a), on = true)
        assertEquals(listOf(a, b), unordered(gala))
        assertTrue(order(gala).isEmpty())
        assertEquals(mapOf(gala to setOf(a, b), recital to setOf(a)), concerts.memberships().first())
        concerts.setMembership(gala, listOf(a), on = false)
        assertEquals(listOf(b), unordered(gala))
        assertEquals(listOf(a), unordered(recital))
    }

    @Test fun `arrange reorders and moves between sections without adding or losing pieces`() = runTest {
        val a = score("A"); val b = score("B"); val c = score("C"); val stranger = score("D")
        val id = concerts.create("Gala")!!
        concerts.add(id, listOf(a, b), ordered = true)
        concerts.add(id, listOf(c), ordered = false)
        concerts.arrange(id, ordered = listOf(c, a, stranger), unordered = emptyList())
        assertEquals("a file not in the concert isn't added; one left out keeps its section", listOf(c, a, b), order(id))
        assertTrue(unordered(id).isEmpty())
        concerts.arrange(id, ordered = listOf(a), unordered = listOf(c, b))
        assertEquals(listOf(a), order(id))
        assertEquals(listOf(c, b), unordered(id))
        concerts.arrange(id, emptyList(), emptyList()) // an editor that hasn't loaded yet
        assertEquals(listOf(a), order(id))
        assertEquals(listOf(c, b), unordered(id))
    }

    @Test fun `removing a piece or deleting the concert keeps the file, deleting the file leaves every concert`() = runTest {
        val a = score("A"); val b = score("B")
        val gala = concerts.create("Gala")!!
        val recital = concerts.create("Recital")!!
        concerts.add(gala, listOf(a, b), ordered = true)
        concerts.add(recital, listOf(a), ordered = true)
        concerts.remove(gala, listOf(b))
        assertEquals(listOf(a), order(gala))
        assertNotNull("removing from the programme never deletes the file", t.library.get(b))
        concerts.delete(gala)
        assertNotNull(t.library.get(a))
        t.library.deleteVideo(a)
        assertTrue(order(recital).isEmpty())
        assertEquals(0, concerts.concerts().first().single().pieceCount)
    }
}
