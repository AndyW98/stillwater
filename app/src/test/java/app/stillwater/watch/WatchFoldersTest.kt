package app.stillwater.watch

import app.stillwater.core.model.StorageMode
import app.stillwater.data.local.FolderFilter
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchFoldersTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private val files = mutableListOf<FoundFile>()
    private lateinit var w: WatchFolders

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"))
        w = WatchFolders(t.db.watchedFolders(), { files.toList() }, t.library) { 7 }
    }
    @After fun tearDown() = t.close()

    private fun file(n: Int) = FoundFile("content://tree/doc$n", "clip$n.mp4", 100)
    private suspend fun rows() = t.db.localFiles().all().map { it.file }

    @Test fun `only new files are added, once, and deletions stick`() = runTest {
        files += listOf(file(1), file(2))
        val folder = t.library.createFolder("Camera")
        assertEquals(0, w.add("content://tree", "DCIM", folder, copy = false, includeExisting = false))
        assertEquals(0, rows().size)

        files += file(3)
        assertEquals(1, w.scanAll())
        val row = rows().single()
        assertEquals("content://tree/doc3", row.input)
        assertEquals(StorageMode.REFERENCE, row.storageMode) // linked, not copied
        assertEquals(folder, row.folderId)
        assertEquals("clip3", row.title)

        t.library.deleteVideo(row.id)
        assertEquals(0, w.scanAll())                       // not re-added
        assertEquals(7L, t.db.watchedFolders().all().single().lastScanAt)
    }

    @Test fun `include existing, copy mode, duplicate watch, remove`() = runTest {
        files += listOf(file(1), file(2))
        assertEquals(2, w.add("content://tree", "Movies", null, copy = true, includeExisting = true))
        t.library.videos(FolderFilter.All).first()
        assertEquals(setOf(StorageMode.MANAGED), rows().map { it.storageMode }.toSet())
        assertEquals(0, w.add("content://tree", "Movies", null, copy = true, includeExisting = true)) // already watched
        w.remove(t.db.watchedFolders().all().single().id)
        assertEquals(0, t.db.watchedFolders().all().size)
    }

    private fun pdf(n: Int) = FoundFile("content://tree/score$n.pdf", "score$n.pdf", 100)

    /** A folder as an older version left it: watched, its videos seen, nothing known about PDFs. */
    private suspend fun legacyFolder(addedExisting: Boolean): Long {
        val dao = t.db.watchedFolders()
        val id = dao.insert(app.stillwater.data.db.WatchedFolderEntity(treeUri = "content://tree", name = "Old", targetFolderId = null, copy = false))
        if (addedExisting) {
            t.library.ingest(app.stillwater.ingest.IngestRequest.File(file(1).uri, keepInPlace = true, folderId = null, displayName = file(1).name))
        }
        dao.markSeen(listOf(app.stillwater.data.db.WatchedSeenEntity(id, file(1).uri)))
        return id
    }

    @Test fun `after upgrade, PDFs already in a folder added without its existing files are not imported`() = runTest {
        legacyFolder(addedExisting = false)
        files += listOf(file(1), pdf(1))
        assertEquals(0, w.scanAll())
        assertEquals(0, rows().size)
        // Only PDFs that arrive later join.
        files += pdf(2)
        assertEquals(1, w.scanAll())
        assertEquals(listOf("content://tree/score2.pdf"), rows().map { it.input })
    }

    @Test fun `after upgrade, PDFs already in a folder added with its existing files are imported`() = runTest {
        legacyFolder(addedExisting = true)
        files += listOf(file(1), pdf(1))
        assertEquals(1, w.scanAll())
        assertEquals(setOf(file(1).uri, pdf(1).uri), rows().map { it.input }.toSet())
        assertEquals(0, w.scanAll())
    }

    @Test fun `a folder added now is never baselined again`() = runTest {
        files += file(1)
        w.add("content://tree", "New", null, copy = false, includeExisting = false)
        files += pdf(1)
        assertEquals(1, w.scanAll()) // a new PDF joins straight away
        // Removing a folder forgets it, so a folder that later gets the same id starts afresh.
        w.remove(t.db.watchedFolders().all().single().id)
        files.clear(); files += file(2)
        assertEquals(1, w.add("content://tree2", "Again", null, copy = false, includeExisting = true))
        files += pdf(2)
        assertEquals(1, w.scanAll())
    }

    @Test fun `only videos and PDFs in a watched folder are picked up`() {
        val dir = tmp.newFolder("tree")
        listOf("a.mp4", "b.pdf", "c.srt", ".hidden.mp4").forEach { java.io.File(dir, it).writeBytes(ByteArray(8)) }
        java.io.File(dir, "sub").mkdir()
        java.io.File(dir, "sub/d.MKV").writeBytes(ByteArray(8))
        val lister = DocumentTreeLister(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val found = lister.listUnder(androidx.documentfile.provider.DocumentFile.fromFile(dir)).map { it.name }.toSet()
        assertEquals(setOf("a.mp4", "b.pdf", "d.MKV"), found)
    }

    @Test fun `watchable kinds are decided by MIME type or extension`() {
        assertEquals(true, DocumentTreeLister.isWatchable("video/mp4", "x"))
        assertEquals(true, DocumentTreeLister.isWatchable(null, "Score.pdf"))
        assertEquals(true, DocumentTreeLister.isWatchable("application/octet-stream", "clip.webm"))
        assertEquals(false, DocumentTreeLister.isWatchable("application/x-subrip", "c.srt"))
        assertEquals(false, DocumentTreeLister.isWatchable(null, "cover.jpg"))
    }
}
