package app.stillwater.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibraryStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val storage by lazy { LibraryStorage(tmp.root) }

    @Test fun `commitTemp places the file in its folder and returns a root-relative path`() {
        storage.tempFile("v1").writeText("x")
        assertEquals("library/f9/v1.mp4", storage.commitTemp("v1", 9, "MP4"))
        assertEquals("library/unsorted/v2.webm", storage.tempFile("v2").let { it.writeText("y"); storage.commitTemp("v2", null, "webm") })
        assertFalse(storage.tempFile("v1").exists())
    }

    @Test fun `extension is sanitized`() {
        storage.tempFile("v").writeText("x")
        assertEquals("library/unsorted/v.bin", storage.commitTemp("v", null, "../.."))
    }

    @Test fun `moveToFolder moves the file and is a no-op for the same folder`() {
        storage.tempFile("v").writeText("x")
        val rel = storage.commitTemp("v", null, "mp4")
        assertEquals(rel, storage.moveToFolder(rel, null))
        val moved = storage.moveToFolder(rel, 4)
        assertEquals("library/f4/v.mp4", moved)
        assertTrue(File(tmp.root, moved).exists())
        assertFalse(File(tmp.root, rel).exists())
    }

    @Test fun `resolve refuses paths that escape the library root`() {
        for (bad in listOf("../outside.mp4", "library/../../x", "library/f1/../../../etc/passwd")) {
            assertTrue("should reject $bad", runCatching { storage.resolve(bad) }.isFailure)
        }
        // A leading slash is treated as relative to the root, never as an absolute path.
        assertTrue(storage.resolve("/etc/passwd").path.startsWith(tmp.root.canonicalPath))
    }

    @Test fun `deleteManaged removes only that video's files`() {
        storage.tempFile("a").writeText("x"); storage.commitTemp("a", 1, "mp4")
        storage.tempFile("ab").writeText("x"); storage.commitTemp("ab", 1, "mp4")
        storage.deleteManaged("a", 1)
        assertEquals(listOf("ab.mp4"), storage.folderDir(1).list()!!.toList())
    }

    @Test fun `media a zip restore staged is removed after ingest, other files are not`() {
        val staging = tmp.newFolder("backup-restore")
        val s = LibraryStorage(tmp.newFolder("lib"), staging)
        val restored = File(staging, "r0-clip.mp4").apply { writeText("x") }
        val elsewhere = tmp.newFile("clip.mp4")
        s.deleteRecordingInput(restored.toURI().toString())
        s.deleteRecordingInput(elsewhere.toURI().toString())
        assertFalse(restored.exists())
        assertTrue(elsewhere.exists())
    }

    @Test fun `ids that could escape the root are refused and nothing is written outside it`() {
        val parent = tmp.root.parentFile
        for (bad in listOf("../x", "../../escaped", "a/b", "", "x.y")) {
            assertTrue("tempFile $bad", runCatching { storage.tempFile(bad) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue("commitTemp $bad", runCatching { storage.commitTemp(bad, null, "xml") }.exceptionOrNull() is IllegalArgumentException)
            assertTrue("thumbnailFile $bad", runCatching { storage.thumbnailFile(bad) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue("deleteTemp $bad", runCatching { storage.deleteTemp(bad) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue("deleteManaged $bad", runCatching { storage.deleteManaged(bad, null) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertFalse(File(tmp.root, "escaped.xml").exists())
        assertFalse(File(parent, "x.jpg").exists())
    }

    @Test fun `generated uuid ids work`() {
        val id = java.util.UUID.randomUUID().toString()
        storage.tempFile(id).writeText("x")
        assertEquals("library/unsorted/$id.mp4", storage.commitTemp(id, null, "mp4"))
        assertEquals("$id.jpg", storage.thumbnailFile(id).name)
    }
}
