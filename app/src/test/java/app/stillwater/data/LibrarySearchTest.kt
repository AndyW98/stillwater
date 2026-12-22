package app.stillwater.data

import app.stillwater.data.db.MusicLabelKind
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.LibrarySearch
import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibrarySearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private val lib get() = t.library

    @Before fun setUp() { t = TestLibrary(tmp.newFolder("lib"), ByteArray(1000)) }
    @After fun tearDown() = t.close()

    @Test fun `every word has to be found, in any order and in any of the names`() {
        val names = listOf("Mozart", "Clarinet")
        assertTrue(LibrarySearch("clarinet  MOZART").matches("Concerto in A", names))
        assertTrue("part of a word", LibrarySearch("conc moz").matches("Concerto in A", names))
        assertFalse("one word is nowhere", LibrarySearch("mozart flute").matches("Concerto in A", names))
        assertTrue("nothing typed", LibrarySearch("   ").matches("Concerto in A"))
    }

    @Test fun `accents don't matter, on either side`() {
        assertTrue(LibrarySearch("dvorak").matches("Serenade", listOf("Dvořák")))
        assertTrue(LibrarySearch("Fauré").matches("Faure: Pavane"))
    }

    @Test fun `characters that mean something in SQL are only characters`() {
        assertFalse(LibrarySearch("%").matches("Pavane"))
        assertFalse(LibrarySearch("_").matches("Pavane"))
        assertTrue(LibrarySearch("100%").matches("100% real"))
    }

    @Test fun `the library finds a score by composer, instrument, genre, group and tag`() = runTest {
        val a = t.add(IngestRequest.Link("https://h/a.mp4", title = "Concerto in A"))
        val b = t.add(IngestRequest.Link("https://h/b.mp4", title = "Sonata"))
        suspend fun label(kind: MusicLabelKind, name: String, id: String) = lib.setMusicLabel(listOf(id), lib.createMusicLabel(kind, name)!!, true)
        label(MusicLabelKind.COMPOSER, "Mozart", a)
        label(MusicLabelKind.INSTRUMENT, "Clarinet", a)
        label(MusicLabelKind.GROUP, "Spring recital", a)
        label(MusicLabelKind.COMPOSER, "Brahms", b)
        label(MusicLabelKind.INSTRUMENT, "Clarinet", b)
        lib.addTag(listOf(b), "encore")
        suspend fun found(query: String, filter: FolderFilter = FolderFilter.All) = lib.videos(filter, query).first().map { it.id }.toSet()

        assertEquals(setOf(a), found("mozart"))
        assertEquals(setOf(a, b), found("clarinet"))
        assertEquals(setOf(b), found("clarinet brahms"))
        assertEquals(setOf(a), found("recital"))
        assertEquals(setOf(b), found("encore"))
        assertEquals("title and label together", setOf(b), found("sonata clarinet"))
        assertEquals(emptySet<String>(), found("mozart sonata"))
        lib.setFavorite(b, true)
        assertEquals("within a view", setOf(b), found("clarinet", FolderFilter.Favorites))

        assertEquals(mapOf(a to "Mozart", b to "Brahms"), lib.composers().first())
        label(MusicLabelKind.COMPOSER, "Anon", a)
        assertEquals("Anon, Mozart", lib.composers().first()[a])
    }
}
