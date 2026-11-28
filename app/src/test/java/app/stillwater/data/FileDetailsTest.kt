package app.stillwater.data

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.data.db.PdfDetailsEntity
import app.stillwater.data.db.RemoteFileEntity
import app.stillwater.data.db.RemoteVideoDetailsEntity
import app.stillwater.data.local.RoomIngestIndex
import app.stillwater.ingest.IngestRequest
import app.stillwater.ingest.IngestResult
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Schema 9: files carry their per-kind details in separate tables that follow the file row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileDetailsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary

    @Before fun setUp() { t = TestLibrary(tmp.newFolder("lib")) }
    @After fun tearDown() = t.close()

    @Test fun `ingest stores a video with its details, and deleting it removes them`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/a.mp4"))
        val row = t.db.localFiles().get(id)!!
        assertEquals(FileKind.VIDEO, row.file.kind)
        assertEquals(60_000L, row.video?.durationMs)
        assertEquals(1280, row.video?.width)
        assertNull(row.pdf)
        t.library.setTags(id, listOf("x"))

        t.library.deleteVideo(id)
        assertNull(t.db.details().video(id))
        assertEquals(emptyList<Any>(), t.db.tags().allLinks())
    }

    @Test fun `finishing an ingest whose row was deleted meanwhile is a no-op`() = runTest {
        val id = t.library.ingest(IngestRequest.Link("https://h/a.mp4"))
        t.db.localFiles().delete(id)
        RoomIngestIndex(t.db).markReady(
            id, IngestResult(
                "T", MediaLocation.Managed("library/unsorted/$id.mp4"), null, 1, 1, null, 1, 1, null,
                kind = FileKind.VIDEO, pageCount = null,
            ),
        )
        assertNull(t.db.localFiles().get(id))
        assertNull(t.db.details().video(id))
    }

    @Test fun `an ingested PDF is stored as a PDF with its page count and no video details`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/papers/score.pdf"))
        val row = t.db.localFiles().get(id)!!
        assertEquals(FileKind.PDF, row.file.kind)
        assertEquals("application/pdf", row.file.mimeType)
        assertEquals(PdfDetailsEntity(id, 12, 0), row.pdf)
        assertNull(row.video)
        assertEquals("thumbnails/$id.jpg", row.file.thumbnailPath)
    }

    @Test fun `reindexing a PDF re-reads its pages and keeps the last page read`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/papers/score.pdf"))
        t.db.details().setLastPage(id, 5)
        t.pdfPageCount = 14
        t.library.reindex(id)
        assertEquals(PdfDetailsEntity(id, 14, 5), t.db.details().pdf(id))
        assertNull(t.db.details().video(id))
    }

    @Test fun `any other file is stored as OTHER with no details rows`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/notes.txt"))
        val row = t.db.localFiles().get(id)!!
        assertEquals(FileKind.OTHER, row.file.kind)
        assertNull(row.video)
        assertNull(row.pdf)
        assertNull(row.file.thumbnailPath)
    }

    @Test fun `pdf details keep the last page`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/a.mp4"))
        t.db.details().upsertPdf(PdfDetailsEntity(id, pageCount = 12))
        t.db.details().setLastPage(id, 7)
        assertEquals(PdfDetailsEntity(id, 12, 7), t.db.details().pdf(id))
        assertEquals(7, t.library.get(id)!!.pdf?.lastPage)
    }

    @Test fun `a peer catalog keeps its video details and forgetting the peer removes them`() = runTest {
        val dao = t.db.remote()
        dao.replaceCatalog(
            "p1", emptyList(),
            files = listOf(RemoteFileEntity("p1", "r1", "Remote", null, 20, "video/mp4", 3, true, 4)),
            videoDetails = listOf(RemoteVideoDetailsEntity("p1", "r1", 2000, 640, 480, "en,de")),
            pdfDetails = emptyList(),
        )
        val row = dao.observeFile("p1", "r1").first()!!
        assertEquals(FileKind.VIDEO, row.file.kind)
        assertEquals(RemoteVideoDetailsEntity("p1", "r1", 2000, 640, 480, "en,de"), row.video)
        assertNull(row.pdf)
        assertEquals(1, dao.observeFiles("p1", true, null, "").first().size)
        assertEquals(0, dao.observeFiles("p2", true, null, "").first().size)

        dao.forget("p1")
        assertNull(dao.file("p1", "r1"))
        t.db.query("SELECT COUNT(*) FROM remote_video_details", null).use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
    }
}
