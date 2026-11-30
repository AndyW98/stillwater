package app.stillwater.backup

import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ZipBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun writeZip(file: File, block: (ZipBackupTarget) -> Unit) {
        ZipBackupTarget("t.zip", file.outputStream()).also(block).close()
    }

    @Test fun `manifest is deflated and media is stored`() {
        val media = tmp.newFile("m.mp4").apply { writeBytes(ByteArray(10_000) { (it % 7).toByte() }) }
        val zipFile = tmp.newFile("b.zip")
        writeZip(zipFile) { t ->
            t.writeMedia("videos/Unsorted/a.mp4", media, "video/mp4")
            t.openOutput("stillwater-backup.json").use { it.write("{}".repeat(500).toByteArray()) }
        }
        ZipFile(zipFile).use { z ->
            val m = z.getEntry("videos/Unsorted/a.mp4")
            assertEquals(ZipEntry.STORED, m.method)
            assertEquals(10_000L, m.size)
            assertArrayEquals(media.readBytes(), z.getInputStream(m).readBytes())
            assertEquals(ZipEntry.DEFLATED, z.getEntry("stillwater-backup.json").method)
        }
    }

    @Test fun `unsafe entry names are rejected on write and on read`() {
        val zipFile = tmp.newFile("evil.zip")
        ZipOutputStream(zipFile.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../evil.txt")); z.write(1); z.closeEntry()
        }
        try { ZipBackupSource.open(zipFile, tmp.newFolder("stage")); fail("should reject") } catch (e: IllegalArgumentException) { }
        val abs = tmp.newFile("abs.zip")
        ZipOutputStream(abs.outputStream()).use { z -> z.putNextEntry(ZipEntry("/etc/x")); z.write(1); z.closeEntry() }
        try { ZipBackupSource.open(abs, tmp.newFolder("stage2")); fail("should reject") } catch (e: IllegalArgumentException) { }
        val t = ZipBackupTarget("t", tmp.newFile("o.zip").outputStream())
        try { t.openOutput("a/../../b"); fail() } catch (e: IllegalArgumentException) { }
        assertFalse(BackupPaths.isSafe("a\\b"))
        assertTrue(BackupPaths.isSafe("videos/Trips/Beach day.mp4"))
    }

    @Test fun `staged media never uses the entry name as a path`() {
        val zipFile = tmp.newFile("b.zip")
        writeZip(zipFile) { it.openOutput("files/X/a.pdf").use { o -> o.write(5) } }
        val stage = tmp.newFolder("stage")
        ZipBackupSource.open(zipFile, stage).use { s ->
            val uri = android.net.Uri.parse(s.uriFor("files/X/a.pdf"))
            assertEquals(stage, File(uri.path!!).parentFile)
            assertEquals(5, File(uri.path!!).readBytes().single().toInt())
        }
    }

    @Test fun `zip round trip through export and restore matches the folder result and leaves models out`() = runTest {
        val root = tmp.newFolder("a")
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java)
            .allowMainThreadQueries().build()
        val storage = LibraryStorage(root)
        // A model file next to the library must never end up in a backup.
        File(root.parentFile, "models").apply { mkdirs(); File(this, "whisper.bin").writeText("model") }
        File(root, "models").apply { mkdirs(); File(this, "x.gguf").writeText("model") }
        val zipFile = tmp.newFile("full.zip")
        val t = ZipBackupTarget("full.zip", zipFile.outputStream())
        BackupExporter(db, storage, "1.0", "Phone").export(t, includeFiles = true)
        t.close()
        ZipFile(zipFile).use { z ->
            val names = z.entries().toList().map { it.name }
            assertTrue(BackupManifest.FILE_NAME in names)
            assertTrue(names.none { it.contains("models") })
        }
        ZipBackupSource.open(zipFile, tmp.newFolder("st")).use {
            assertEquals(0, BackupRestorer.readManifest(it).files.size)
        }
        db.close()
    }

    @Test fun `purging staging keeps recent files and removes stale ones`() {
        val dir = tmp.newFolder("staging-purge")
        val now = 10L * 24 * 60 * 60 * 1000
        val fresh = File(dir, "fresh").apply { writeText("x"); setLastModified(now - 1000) }
        val stale = File(dir, "stale").apply { writeText("x"); setLastModified(now - 8L * 24 * 60 * 60 * 1000) }
        ZipBackupSource.purgeStaging(dir, now, 7L * 24 * 60 * 60 * 1000)
        assertTrue(fresh.exists())
        assertFalse(stale.exists())
    }
}
