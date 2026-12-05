package app.stillwater.ui.concerts

import app.stillwater.concerts.ConcertLibrary
import app.stillwater.concerts.ProgrammeItem
import app.stillwater.concerts.ProgrammeOrder
import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConcertsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var concerts: ConcertLibrary
    private var today = LocalDate.of(2026, 12, 2)
    private lateinit var vm: ConcertsViewModel

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        t = TestLibrary(tmp.newFolder("lib"))
        concerts = ConcertLibrary(t.db.concerts())
        vm = ConcertsViewModel(concerts, t.library) { today }
    }

    @After fun tearDown() {
        t.close()
        Dispatchers.resetMain()
    }

    private fun <T> await(block: suspend () -> T) = runBlocking { withTimeout(5_000) { block() } }
    private fun score(name: String) = await { t.add(IngestRequest.Link("https://h/$name.pdf", title = name)) }

    @Test fun `upcoming and past follow the injected day`() {
        await {
            concerts.create("Last month", LocalDate.of(2026, 11, 1))
            concerts.create("Christmas", LocalDate.of(2026, 12, 24))
            concerts.create("Undated")
        }
        val s = await { vm.schedule.first { it.upcoming.size + it.past.size == 3 } }
        assertEquals(listOf("Christmas", "Undated"), s.upcoming.map { it.name })
        assertEquals(listOf("Last month"), s.past.map { it.name })
        today = LocalDate.of(2027, 1, 1)
        val later = ConcertsViewModel(concerts, t.library) { today }
        assertEquals(listOf("Christmas", "Last month"), await { later.schedule.first { it.past.size == 2 } }.past.map { it.name })
    }

    @Test fun `add pieces, reorder by drag, move between sections and remove`() {
        val a = score("Allegro"); val b = score("Bourree"); val c = score("Canon")
        val id = await { concerts.create("Gala")!! }
        vm.open(id)
        assertEquals("every PDF is a candidate", listOf("Allegro", "Bourree", "Canon"),
            await { vm.candidates.first { it.size == 3 } }.map { it.title })
        vm.addPieces(listOf(a, b))
        assertEquals(listOf(a, b, "divider"), await { vm.programme.first { it.size == 3 } }.map { it.key })
        assertEquals("pieces already in the concert aren't offered", listOf(c), await { vm.candidates.first { it.size == 1 } }.map { it.id })
        await { concerts.setMembership(id, listOf(c), on = true) } // from the library: Unordered
        val rows = await { vm.programme.first { it.size == 4 } }
        assertEquals(listOf(a, b, "divider", c), rows.map { it.key })

        // Drag c (index 3) to the top, across the divider.
        vm.arrange(ProgrammeOrder.move(rows, 3, 0))
        assertEquals(listOf(c, a, b, "divider"), await { vm.programme.first { it.first().key == c } }.map { it.key })
        vm.moveToSection(a, ordered = false)
        assertEquals(listOf(c, b, "divider", a), await { vm.programme.first { it.last().key == a } }.map { it.key })

        val piece = (vm.programme.value.first { it.key == b } as ProgrammeItem.Piece).piece
        vm.remove(piece)
        await { vm.programme.first { it.size == 3 } }
        assertTrue("removing from the programme keeps the file", await { t.library.get(b) } != null)
    }

    @Test fun `add pieces offers standalone MusicXML and the source PDF instead of its generated duplicate`() {
        val pdf = score("Original")
        val imported = await {
            t.add(IngestRequest.File("file:///standalone.musicxml", keepInPlace = false, title = "Imported"))
        }
        await {
            val derivative = t.library.addMusicXml(pdf, "<score-partwise/>", "Derived", folderId = null)
            t.pipeline.process(derivative)
        }
        vm.open(await { concerts.create("Gala")!! })

        assertEquals(setOf(pdf, imported), await { vm.candidates.first { it.isNotEmpty() } }.map { it.id }.toSet())
    }
}
