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
}
