package app.stillwater.midi

import app.stillwater.conversions.ConversionCoordinator
import app.stillwater.conversions.ConversionCoordinatorTest
import app.stillwater.conversions.RunnerUpdate
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.FolderFilter
import app.stillwater.ingest.IngestRequest
import app.stillwater.score.ScoreTransposition
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exporting a score's MIDI into the library (#97): queued once, kept with its score, replaced when made again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MidiExportsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var queue: ConversionCoordinator
    private lateinit var exports: MidiExports
    private val runner = ConversionCoordinatorTest.FakeRunner()
    private val facts = ConversionCoordinatorTest.FakeFacts()
    private var xml: String? = score("C")
    private var transposition = ScoreTransposition()
    private var ready = true

    private fun score(step: String) = "<score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>Oboe</part-name></score-part></part-list>" +
        "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>1</divisions></attributes>" +
        "<note><pitch><step>$step</step><octave>4</octave></pitch><duration>4</duration></note></measure></part></score-partwise>"

    @Before fun setUp() {
        t = TestLibrary(tmp.root)
        queue = ConversionCoordinator(t.db.conversions(), runner, facts)
        exports = MidiExports(t.library, t.db.versions(), { queue }, { xml }, { transposition }) { id ->
            if (ready) t.pipeline.process(id)
            ready
        }
    }

    @After fun tearDown() = t.close()

    private suspend fun addScore(title: String = "Sonata (MusicXML)") =
        t.add(IngestRequest.File("content://docs/sonata.musicxml", keepInPlace = false, title = title, expectedKind = FileKind.OTHER))

    @Test fun `an export is a MIDI file that belongs to its score`() = runTest {
        val source = addScore()
        val done = exports.export(source, "result")
        assertEquals("result", done.fileId)
        assertEquals(1, done.measures)
        val file = checkNotNull(t.library.get("result"))
        assertEquals("Sonata (MIDI)", file.title)
        assertEquals(IngestStatus.READY, file.status)
        assertEquals(listOf("result"), t.db.versions().linkedFrom(source, MidiExports.RELATION))
        assertEquals("the library lists the score only", listOf(source), t.library.visibleVideos(FolderFilter.All).first().map { it.id })
        assertTrue("the staged copy is gone", java.io.File(tmp.root, "recordings-pending").listFiles().orEmpty().isEmpty())
    }

    @Test fun `files made from a score are listed and counted under it, and imported MIDI on its own`() = runTest {
        val folder = t.library.createFolder("Trio")
        val pdf = t.add(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score", folderId = folder, expectedKind = FileKind.PDF))
        val xml = t.library.addMusicXml(pdf, "<score-partwise version=\"4.0\"/>", "Score (MusicXML)", folder).also { t.pipeline.process(it) }
        t.library.addMidi(xml, MidiBytes.trio(), "Score (MIDI)", folder, "made")
        t.pipeline.process("made")
        val imported = t.add(IngestRequest.File("content://docs/waltz.mid", keepInPlace = false, title = "Waltz", folderId = folder, expectedKind = FileKind.MIDI))

        assertEquals(setOf(pdf, imported), t.library.visibleVideos(FolderFilter.InFolder(folder)).first().map { it.id }.toSet())
        t.library.folderOverview().first().let {
            assertEquals("the count is what the folder lists", 2, it.folders.single().videoCount)
            assertEquals(2, it.total)
            assertEquals(0, it.unsorted)
        }
        assertEquals("opens from the PDF", pdf, t.library.scoreOfMidi("made"))
        assertNull(t.library.scoreOfMidi(imported))

        t.library.deleteVideo(pdf)
        assertEquals("the MusicXML now stands for the score", setOf(xml, imported), t.library.visibleVideos(FolderFilter.All).first().map { it.id }.toSet())
        assertEquals(xml, t.library.scoreOfMidi("made"))
        assertEquals(2, t.library.folderOverview().first().total)
        t.library.deleteVideo(xml)
        assertEquals(setOf("made", imported), t.library.visibleVideos(FolderFilter.All).first().map { it.id }.toSet())
        assertNull(t.library.scoreOfMidi("made"))
    }

    @Test fun `without its score an export shows in the library`() = runTest {
        val source = addScore()
        exports.export(source, "result")
        t.library.deleteVideo(source)
        assertEquals(listOf("result"), t.library.visibleVideos(FolderFilter.All).first().map { it.id })
    }

    @Test fun `an interrupted export finishes as the same file`() = runTest {
        val source = addScore()
        ready = false
        assertThrows(ScoreToMidiException::class.java) { kotlinx.coroutines.runBlocking { exports.export(source, "result") } }
        ready = true
        exports.export(source, "result")
        exports.export(source, "result")
        assertEquals(listOf("result"), t.db.versions().linkedFrom(source, MidiExports.RELATION))
    }

    @Test fun `a new export replaces the last one only once it is ready`() = runTest {
        val source = addScore()
        exports.export(source, "first")
        ready = false
        runCatching { exports.export(source, "second") }
        assertEquals(IngestStatus.READY, t.library.get("first")?.status)
        ready = true
        exports.export(source, "second")
        assertNull(t.library.get("first"))
        assertEquals(IngestStatus.READY, t.library.get("second")?.status)
    }

    @Test fun `asking again makes a new export only when the score or its transposition changed`() = runTest {
        val source = addScore()
        val first = exports.request(source)
        assertEquals("while it runs", first, exports.request(source))
        queue.applyUpdate(RunnerUpdate.Completed(first, "midi-1", 1, emptyList()))
        facts.ready += "midi-1"
        assertEquals("once done", first, exports.request(source))

        xml = score("D")
        val edited = exports.request(source)
        assertNotEquals(first, edited)
        queue.applyUpdate(RunnerUpdate.Completed(edited, "midi-2", 1, emptyList()))
        facts.ready += "midi-2"
        transposition = ScoreTransposition(adjustment = 2)
        assertNotEquals(edited, exports.request(source))
    }

    @Test fun `a score that can't be read says so`() = runTest {
        val source = addScore()
        fun message(block: suspend () -> Unit) =
            assertThrows(ScoreToMidiException::class.java) { kotlinx.coroutines.runBlocking { block() } }.message
        xml = null
        assertEquals("This score can't be read.", message { exports.request(source) })
        xml = "not xml"
        assertEquals("This score can't be read.", message { exports.export(source, "result") })
        assertEquals("The score is no longer available.", message { exports.request("gone") })
        assertNull(t.library.get("result"))
    }
}
