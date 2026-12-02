package app.stillwater.ingest

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.StorageMode
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentUriAcquirerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(70_000) { it.toByte() }
    private val released = mutableListOf<String>()

    private fun acquirer(storage: LibraryStorage) = ContentUriAcquirer(
        ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, storage,
    ) { released += it }

    @Test fun `copy mode copies bytes into the folder and releases the grant`() = runTest {
        val src = tmp.newFile("Holiday_Clip.mp4").apply { writeBytes(bytes) }
        val storage = LibraryStorage(tmp.newFolder("lib"))
        val uri = Uri.fromFile(src).toString()
        val progress = mutableListOf<Float?>()
        val a = acquirer(storage).acquire(AcquireJob("v1", uri, StorageMode.MANAGED, 2)) { progress += it }

        val rel = (a.location as MediaLocation.Managed).relativePath
        assertEquals("library/f2/v1.mp4", rel)
        assertArrayEquals(bytes, storage.resolve(rel).readBytes())
        assertEquals(bytes.size.toLong(), a.sizeBytes)
        assertEquals("Holiday Clip", a.titleHint)
        assertEquals(1f, progress.last())
        assertEquals(listOf(uri), released)
    }

    @Test fun `reference mode indexes in place without copying`() = runTest {
        val src = tmp.newFile("keep.mp4").apply { writeBytes(bytes) }
        val storage = LibraryStorage(tmp.newFolder("lib"))
        val uri = Uri.fromFile(src).toString()
        val a = acquirer(storage).acquire(AcquireJob("v2", uri, StorageMode.REFERENCE, null)) {}
        assertEquals(MediaLocation.Reference(uri), a.location)
        assertEquals(bytes.size.toLong(), a.sizeBytes)
        assertEquals(null, storage.folderDir(null).list()?.firstOrNull())
        assertEquals(emptyList<String>(), released)
    }

    @Test fun `a file uri photo gets its type from its name, and is stored as jpg`() = runTest {
        // Android reports no type for file:// URIs (staged camera photos, shared files): the extension decides.
        val src = tmp.newFile("IMG_2041.JPG").apply { writeBytes(byteArrayOf(-1, -40, -1)) }
        val storage = LibraryStorage(tmp.newFolder("lib"))
        val a = acquirer(storage).acquire(AcquireJob("p1", Uri.fromFile(src).toString(), StorageMode.MANAGED, null)) {}
        assertEquals("image/jpeg", a.mimeType)
        assertEquals("jpg", (a.location as app.stillwater.core.model.MediaLocation.Managed).relativePath.substringAfterLast('.'))
    }

    @Test fun `unreadable file fails`() = runTest {
        val storage = LibraryStorage(tmp.newFolder("lib"))
        val missing = Uri.fromFile(java.io.File(tmp.root, "nope.mp4")).toString()
        val e = runCatching { acquirer(storage).acquire(AcquireJob("v3", missing, StorageMode.MANAGED, null)) {} }.exceptionOrNull()
        assert(e != null)
    }
}
