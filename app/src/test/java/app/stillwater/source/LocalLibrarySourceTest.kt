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
}
