package app.stillwater.backup

import app.stillwater.playback.PlaybackStateEntity
import app.stillwater.testing.TestLibrary
import app.stillwater.versions.FileLinkEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.io.File

/** A damaged or hostile backup must not corrupt the library or write outside it (#53, #57, #90). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRestoreIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var backup: File
    private lateinit var target: FileBackupTarget
    private lateinit var libRoot: File

    @Before fun setUp() {
        libRoot = tmp.newFolder("lib")
        t = TestLibrary(libRoot)
        backup = tmp.newFolder("backup")
        File(backup, "files").mkdirs()
        target = FileBackupTarget(backup)
    }

    @After fun tearDown() = t.close()

    private fun file(id: String, versions: List<BackupVersion> = emptyList(), favorite: Boolean = false) = BackupFile(
        id = id, title = "Score $id", origin = "LOCAL_FILE", storageMode = "MANAGED", addedAt = 1,
        file = "files/$id.pdf", kind = "PDF", versions = versions, favorite = favorite,
    ).also { File(backup, "files/$id.pdf").writeText("pdf $id") }

    private fun manifest(files: List<BackupFile>, links: List<BackupLink> = emptyList(), playback: List<BackupPlayback> = emptyList()) =
        BackupManifest(exportedAt = 1, appVersion = "t", device = "Phone", files = files, links = links, playback = playback)

    private fun restore(m: BackupManifest, existing: Set<String> = emptySet()): RestoreResult = runBlocking {
        val plan = RestorePlanner.plan(m, existing, target::exists, { false }, true)
        BackupRestorer(t.db, t.library, t.storage).restore(target, plan).also { r ->
            t.db.localFiles().allIds().forEach { runCatching { t.pipeline.process(it) } }
        }
    }

    @Test fun `a version whose payload path escapes the library is refused and nothing is written outside`() {
        val evil = BackupVersion("v1", kind = "PDF_INK", deviceName = "Phone", createdAt = 1, payload = "../../evil.ink")
        File(backup, "evil.ink").writeText("x")
        assertThrows(IllegalArgumentException::class.java) { restore(manifest(listOf(file("a", listOf(evil))))) }
        assertTrue(runBlocking { t.db.versions().versionsOf("a") }.isEmpty())
        assertFalse(File(tmp.root, "evil.ink").exists())
        assertFalse(File(libRoot.parentFile.parentFile, "evil.ink").exists())
    }

    @Test fun `a version id that is not a safe name never becomes a path or a row`() {
        val evil = BackupVersion("../up", kind = "PDF_INK", deviceName = "Phone", createdAt = 1, payload = "versions/../up.ink")
        assertThrows(IllegalArgumentException::class.java) { restore(manifest(listOf(file("a", listOf(evil))))) }
        assertTrue(runBlocking { t.db.versions().versionsOf("a") }.isEmpty())
        assertFalse(File(libRoot, "up.ink").exists())
    }

    @Test fun `a version payload missing from the backup leaves no row and no half-copied file`() {
        val gone = BackupVersion("v2", kind = "PDF_INK", deviceName = "Phone", createdAt = 1, payload = "versions/v2.ink")
        assertThrows(java.io.IOException::class.java) { restore(manifest(listOf(file("a", listOf(gone))))) }
        assertNull(runBlocking { t.db.versions().version("v2") })
        val dir = File(libRoot, "versions")
        assertTrue(dir.listFiles().orEmpty().toList().toString(), dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun `an intact version restores its exact bytes`() {
        File(backup, "versions").mkdirs()
        File(backup, "versions/v3.ink").writeBytes(byteArrayOf(9, 8, 7))
        val v = BackupVersion("v3", kind = "PDF_INK", deviceName = "Phone", createdAt = 5, payload = "versions/v3.ink", name = "Mine")
        restore(manifest(listOf(file("a", listOf(v)))))
        val row = runBlocking { t.db.versions().version("v3") }
        assertNotNull(row)
        assertEquals("a", row!!.fileId)
        assertEquals(listOf<Byte>(9, 8, 7), t.storage.resolve(row.payloadPath).readBytes().toList())
    }

    @Test fun `entries with unsafe ids are not restored and nothing links to them`() {
        val ok = file("good")
        val bad = BackupFile(id = "../bad", title = "Bad", origin = "LOCAL_FILE", storageMode = "MANAGED", addedAt = 1, file = "files/good.pdf", kind = "PDF")
        val m = manifest(
            listOf(ok, bad),
            links = listOf(BackupLink("good", "../bad", "RECORDING_OF")),
            playback = listOf(BackupPlayback("local/../bad", 5, null, false, 1)),
        )
        val r = restore(m)
        assertEquals(1, r.queued)
        assertEquals(listOf("good"), runBlocking { t.db.localFiles().allIds() })
        assertTrue(runBlocking { t.db.versions().allLinks() }.isEmpty())
        assertNull(runBlocking { t.db.playback().get("local/../bad") })
    }

    @Test fun `restoring over an existing library keeps the saved position and only links files that exist`() {
        val existing = runBlocking { t.add(app.stillwater.ingest.IngestRequest.Link("https://h/x.pdf")) }
        runBlocking { t.db.playback().upsert(PlaybackStateEntity("local/$existing", 5_000, 9_000, false, 10)) }
        val m = manifest(
            listOf(file(existing), file("new")),
            links = listOf(BackupLink("new", existing, "RECORDING_OF"), BackupLink("new", "missing", "RECORDING_OF")),
            playback = listOf(BackupPlayback("local/$existing", 1_000, 9_000, true, 1), BackupPlayback("local/gone", 1, null, false, 1)),
        )
        restore(m, existing = setOf(existing))
        assertEquals(5_000L, runBlocking { t.db.playback().get("local/$existing") }!!.positionMs) // the device's own position wins
        assertNull(runBlocking { t.db.playback().get("local/gone") }) // a position for a file nobody has is dropped
        val links = runBlocking { t.db.versions().allLinks() }
        assertEquals(listOf(FileLinkEntity("new", existing, "RECORDING_OF")), links)
    }
}
