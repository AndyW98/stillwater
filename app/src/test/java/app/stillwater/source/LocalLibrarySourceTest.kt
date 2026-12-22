package app.stillwater.source

import app.stillwater.core.model.Provenance
import app.stillwater.data.local.FolderFilter
import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalLibrarySourceTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var source: LocalLibrarySource

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"))
        source = LocalLibrarySource(t.library)
    }

    @After fun tearDown() = t.close()

    @Test fun `cards carry thumbnail files and details carry folder names`() = runTest {
        val f = t.library.createFolder("Family")
        val id = t.add(IngestRequest.Link("https://h/party.mp4", folderId = f))
        val card = source.files(FolderFilter.All, "").first().single()
        assertTrue(card.thumbnail is File)
        assertEquals(SourceId.ThisDevice, card.sourceId)

        val d = source.file(id).first { it != null }!!
        assertEquals(Provenance.LOCAL, d.provenance)
        assertEquals("Family", d.folderName)
        assertEquals("https://h/party.mp4", d.sourceUrl)
        assertEquals(false, d.isReference)
    }

    @Test fun `open uses file uris for managed media and the original uri for references`() = runTest {
        val managed = t.add(IngestRequest.Link("https://h/a.mp4"))
        val ref = t.add(IngestRequest.File("content://docs/7", keepInPlace = true))
        val opened = source.open(managed)
        assertTrue(opened is OpenTarget.Video)
        assertTrue((opened as OpenTarget.Video).uri.startsWith("file://"))
        assertEquals("content://docs/7", (source.open(ref) as OpenTarget.Video).uri)
        assertEquals(true, source.file(ref).first { it != null }!!.isReference)
        assertEquals(null, source.open("missing"))
    }

    @Test fun `a local PDF opens in the reader at its saved page`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/manual.pdf"))
        t.library.setLastPage(id, 5)
        val opened = source.open(id) as OpenTarget.Pdf
        assertTrue(opened.uri.startsWith("file://"))
        assertEquals(5, opened.lastPage)
        assertEquals(false, opened.isRemote)
    }

    @Test fun `a local MIDI file opens in the app and can go to another one`() = runTest {
        val id = t.add(IngestRequest.File("file:///waltz.mid", keepInPlace = false))
        val opened = source.open(id) as OpenTarget.Midi
        assertTrue(opened.uri.endsWith("$id.mid"))
        assertEquals(false, opened.isRemote)
        assertEquals("audio/midi", source.shareTarget(id)!!.mimeType)
    }

    @Test fun `MIDI files added before Stillwater read them are recognised`() = runTest {
        val byName = t.add(IngestRequest.File("file:///waltz.mid", keepInPlace = false))
        val byType = t.add(IngestRequest.File("content://x/7.mid", keepInPlace = true))
        t.db.openHelper.writableDatabase.execSQL("UPDATE local_files SET kind = 'VIDEO'")
        t.db.openHelper.writableDatabase.execSQL("UPDATE local_files SET mimeType = NULL WHERE id = '$byName'")
        t.db.openHelper.writableDatabase.execSQL("UPDATE local_files SET location = 'content://x/7' WHERE id = '$byType'")
        for (id in listOf(byName, byType)) assertTrue(source.open(id) is OpenTarget.Midi)
    }

    @Test fun `library and search show the source PDF and standalone MusicXML without deleting its derivative`() = runTest {
        val pdf = t.add(IngestRequest.Link("https://h/score.pdf", title = "Original score"))
        val imported = t.add(IngestRequest.File("file:///standalone.musicxml", keepInPlace = false, title = "Imported score"))
        val derivative = t.library.addMusicXml(pdf, "<score-partwise/>", "Converted draft", folderId = null)
        t.pipeline.process(derivative)

        assertEquals(setOf(pdf, imported), source.files(FolderFilter.All, "").first().map { it.id }.toSet())
        assertTrue(source.files(FolderFilter.All, "Converted draft").first().isEmpty())
        assertTrue(source.open(pdf) is OpenTarget.Pdf)
        assertTrue(source.open(derivative) is OpenTarget.External)
        assertEquals(listOf(derivative), t.db.versions().linkedFrom(pdf, app.stillwater.score.PlayAlongSources.RELATION))
    }

    @Test fun `a generated MusicXML reappears when its source PDF is deleted and stays when only unrelated files go`() = runTest {
        val pdf = t.add(IngestRequest.Link("https://h/score.pdf", title = "Original score"))
        val derivative = t.library.addMusicXml(pdf, "<score-partwise/>", "Converted draft", folderId = null)
        t.pipeline.process(derivative)
        assertEquals(setOf(pdf), source.files(FolderFilter.All, "").first().map { it.id }.toSet())

        t.library.deleteVideo(pdf)

        assertEquals(setOf(derivative), source.files(FolderFilter.All, "").first().map { it.id }.toSet())
        assertTrue(t.library.get(derivative) != null)
    }

    @Test fun `a MusicXML generated from a photo is hidden behind the photo`() = runTest {
        val photo = t.add(IngestRequest.Link("https://h/page.mp4", title = "Page photo"))
        t.db.openHelper.writableDatabase.execSQL("UPDATE local_files SET kind = 'OTHER', mimeType = 'image/jpeg' WHERE id = '$photo'")
        val derivative = t.library.addMusicXml(photo, "<score-partwise/>", "Photo draft", folderId = null)
        t.pipeline.process(derivative)

        assertEquals(setOf(photo), source.files(FolderFilter.All, "").first().map { it.id }.toSet())
        assertEquals(setOf(derivative), t.library.generatedIds().first())
    }

    @Test fun `other files open externally through the content uri for managed files and the original uri for links`() = runTest {
        val shared = LocalLibrarySource(t.library, sharedUri = { f -> "content://test.files/library/${f.name}" })
        val managed = t.add(IngestRequest.Link("https://h/notes.txt"))
        val linked = t.add(IngestRequest.File("content://docs/notes.txt", keepInPlace = true))

        val m = shared.open(managed) as OpenTarget.External
        assertEquals("content://test.files/library/$managed.txt", m.uri)
        assertEquals("text/plain", m.mimeType)
        assertEquals("content://docs/notes.txt", (shared.open(linked) as OpenTarget.External).uri)
    }
}
