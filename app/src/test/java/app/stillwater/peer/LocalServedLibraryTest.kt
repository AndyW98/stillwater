package app.stillwater.peer

import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.IngestRequest
import app.stillwater.peer.server.LocalServedLibrary
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalServedLibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val payload = ByteArray(4096) { (it % 97).toByte() }
    private lateinit var t: TestLibrary
    private lateinit var served: LocalServedLibrary

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"), payload)
        served = LocalServedLibrary(t.library, ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, "me")
    }

    @After fun tearDown() = t.close()

    @Test fun `snapshot lists only ready videos with folders and thumbnail flag`() = runTest {
        val folder = t.library.createFolder("Trips")
        val ready = t.add(IngestRequest.Link("https://h/a.mp4", folderId = folder))
        t.library.ingest(IngestRequest.Link("https://h/still-downloading.mp4")) // never processed

        val snap = served.snapshot()
        assertEquals("me", snap.installId)
        assertEquals(listOf("Trips"), snap.folders.map { it.name })
        val v = snap.videos.single()
        assertEquals(ready, v.id)
        assertEquals(folder, v.folderId)
        assertEquals(60_000L, v.durationMs)
        assertEquals(true, v.hasThumbnail)
    }

    @Test fun `media handle streams from an offset, unknown or unready ids are not served`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/a.mp4"))
        val pending = t.library.ingest(IngestRequest.Link("https://h/b.mp4"))

        val h = served.openMedia(id)!!
        assertEquals(payload.size.toLong(), h.length)
        assertArrayEquals(payload.copyOfRange(100, payload.size), h.openAt(100).use { it.readBytes() })
        assertNull(served.openMedia(pending))
        assertNull(served.openMedia("nope"))
        assertNotNull(served.thumbnail(id))
    }

    @Test fun `until the typed catalog, peers are served videos only`() = runTest {
        val video = t.add(IngestRequest.Link("https://h/a.mp4"))
        val pdf = t.add(IngestRequest.Link("https://h/score.pdf"))
        val other = t.add(IngestRequest.Link("https://h/notes.txt"))

        assertEquals(listOf(video), served.snapshot().videos.map { it.id })
        assertNotNull(served.openMedia(video))
        for (id in listOf(pdf, other)) {
            assertNull(served.openMedia(id))
            assertNull(served.thumbnail(id))
            assertNull(served.subtitle(id, "en"))
        }
    }
}
