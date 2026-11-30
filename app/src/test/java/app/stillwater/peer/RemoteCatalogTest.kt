package app.stillwater.peer

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.LocalFileEntity
import app.stillwater.peer.protocol.FileDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerProtocol
import app.stillwater.peer.protocol.VersionDto
import app.stillwater.source.PeerVersionCatalog
import app.stillwater.source.toCatalog
import app.stillwater.testing.TestLibrary
import app.stillwater.versions.FileHashEntity
import app.stillwater.versions.FileVersionEntity
import app.stillwater.versions.VersionRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A peer's catalog with versions: the wire shape, the cached rows, and the merged tree's ink. */
@RunWith(RobolectricTestRunner::class)
class RemoteCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private val server = MockWebServer()

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"))
        server.start()
    }

    @After fun tearDown() {
        server.close()
        t.close()
    }

    private val score = FileDto(
        id = "p1", title = "Prelude", kind = "PDF", pageCount = 4, sha256 = "abc",
        versions = listOf(
            VersionDto("v1", deviceName = "Tablet", createdAt = 10, kind = "PDF_INK", name = "Gig"),
            VersionDto("v2", parentId = "v1", deviceName = "Tablet", createdAt = 20, kind = "PDF_INK"),
            // Made on the tablet on top of a version from this device ("me"), and one from a third device.
            VersionDto("v3", parentId = "mine", parentPeerId = "me", deviceName = "Tablet", createdAt = 30, kind = "PDF_INK"),
            VersionDto("v4", parentId = "w9", parentPeerId = "laptop", deviceName = "Tablet", createdAt = 40, kind = "PDF_INK"),
        ),
    )

    @Test fun `a catalog with versions survives the wire and becomes remote rows`() {
        val dto = LibraryDto("tab", emptyList(), emptyList(), listOf(score))
        val back = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), PeerProtocol.json.encodeToString(LibraryDto.serializer(), dto))
        assertEquals(dto, back)

        val c = back.toCatalog("tab", now = 5)
        assertEquals("abc", c.files.single().sha256)
        assertEquals(listOf("v1", "v2", "v3", "v4"), c.versions.map { it.versionId })
        assertTrue(c.versions.all { it.peerId == "tab" && it.remoteFileId == "p1" })
        assertEquals(listOf(null, "v1", "mine", "w9"), c.versions.map { it.parentId })
        assertEquals(listOf(null, null, "me", "laptop"), c.versions.map { it.parentPeerId })
        assertEquals("Gig", c.versions[0].name)
        assertEquals("Tablet", c.versions[0].deviceName)
    }

    @Test fun `an older peer's catalog without hashes or versions still parses`() {
        val json = """{"installId":"tab","folders":[],"videos":[],
            "files":[{"id":"p1","title":"Prelude","kind":"PDF","pageCount":4}]}"""
        val dto = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), json)
        val f = dto.files.single()
        assertNull(f.sha256)
        assertEquals(emptyList<VersionDto>(), f.versions)
        val c = dto.toCatalog("tab", now = 5)
        assertNull(c.files.single().sha256)
        assertTrue(c.versions.isEmpty())
        // And a version entry with only the required fields.
        val v = PeerProtocol.json.decodeFromString(VersionDto.serializer(), """{"id":"v","deviceName":"Tab","createdAt":1,"kind":"PDF_INK"}""")
        assertEquals(VersionDto("v", deviceName = "Tab", createdAt = 1, kind = "PDF_INK"), v)
    }

    @Test fun `peer versions of the same content merge as nodes, online only when the peer is`() = runBlocking {
        val c = LibraryDto("tab", emptyList(), emptyList(), listOf(score, score.copy(id = "p2", sha256 = "other", versions = listOf(
            VersionDto("x", deviceName = "Tablet", createdAt = 1, kind = "PDF_INK"),
        )))).toCatalog("tab", now = 5)
        t.db.remote().replaceCatalog("tab", c.folders, c.files, c.videoDetails, c.pdfDetails, c.versions)
        val peers = MutableStateFlow(listOf(PeerState("tab", "Tablet", online = true, baseUrl = server.url("/").toString().trimEnd('/'))))
        val catalog = PeerVersionCatalog(t.db.versions(), { peers }, OkHttpClient(), thisInstall = { "me" })

        val nodes = catalog.observe("abc").first()
        assertEquals(listOf("v1", "v2", "v3", "v4"), nodes.map { it.id })
        assertTrue(nodes.all { !it.local && it.available && it.peerId == "tab" && it.remoteFileId == "p1" })
        assertEquals(
            listOf(null, VersionRef.Remote("tab", "v1"), VersionRef.Local("mine"), VersionRef.Remote("laptop", "w9")),
            nodes.map { it.parent },
        )
        assertEquals(VersionRef.Remote("tab", "v2"), nodes[1].ref) // what a version drawn on top of it records

        // The ink streams from the peer's route into memory.
        server.enqueue(MockResponse.Builder().body(Buffer().write(byteArrayOf(9, 8, 7))).build())
        assertArrayEquals(byteArrayOf(9, 8, 7), catalog.ink(nodes[1]))
        assertEquals(PeerProtocol.versionInkPath("p1", "v2"), server.takeRequest().url.encodedPath)
        server.enqueue(MockResponse.Builder().code(404).build())
        assertTrue(runCatching { catalog.ink(nodes[1]) }.exceptionOrNull() is java.io.IOException)

        peers.value = listOf(PeerState("tab", "Tablet", online = false, baseUrl = null))
        val offline = catalog.observe("abc").first()
        assertTrue(offline.none { it.available })
        assertTrue(runCatching { catalog.ink(offline[0]) }.exceptionOrNull() is java.io.IOException)
    }

    @Test fun `refreshing the catalog replaces a peer's versions`() = runBlocking {
        val first = LibraryDto("tab", emptyList(), emptyList(), listOf(score)).toCatalog("tab", now = 5)
        t.db.remote().replaceCatalog("tab", first.folders, first.files, first.videoDetails, first.pdfDetails, first.versions)
        val second = LibraryDto("tab", emptyList(), emptyList(), listOf(score.copy(versions = score.versions.take(1)))).toCatalog("tab", now = 6)
        t.db.remote().replaceCatalog("tab", second.folders, second.files, second.videoDetails, second.pdfDetails, second.versions)
        assertEquals(listOf("v1"), t.db.versions().remoteVersionsOf("tab", "p1").map { it.versionId })
        t.db.remote().forget("tab")
        assertTrue(t.db.versions().remoteVersionsOf("tab", "p1").isEmpty())
    }

    @Test fun `this device serves its versions and content hashes in the catalog`() = runBlocking {
        val served = app.stillwater.peer.server.LocalServedLibrary(
            t.library, androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, "me",
            versions = t.db.versions(), storage = t.storage,
        )
        val pdf = t.add(app.stillwater.ingest.IngestRequest.Link("https://h/score.pdf"))
        t.db.versions().putHash(FileHashEntity(pdf, "abc"))
        t.db.versions().insertVersion(FileVersionEntity("a", pdf, null, null, null, "PDF_INK", "Gig", "Phone", 10, "versions/a.ink"))
        t.db.versions().insertVersion(FileVersionEntity("b", pdf, "a", null, null, "PDF_INK", null, "Phone", 20, "versions/b.ink"))
        t.db.versions().insertVersion(FileVersionEntity("c", pdf, null, "tab", "v2", "PDF_INK", null, "Phone", 30, "versions/c.ink"))
        t.storage.resolve("versions/a.ink").apply { parentFile?.mkdirs() }.writeBytes(byteArrayOf(1, 2))

        val f = served.snapshot().files.single { it.id == pdf }
        assertEquals("abc", f.sha256)
        assertEquals(
            listOf(
                VersionDto("a", null, null, "Gig", "Phone", 10, "PDF_INK"),
                VersionDto("b", "a", null, null, "Phone", 20, "PDF_INK"),
                VersionDto("c", "v2", "tab", null, "Phone", 30, "PDF_INK"),
            ),
            f.versions,
        )
        assertArrayEquals(byteArrayOf(1, 2), served.versionInk(pdf, "a")!!.readBytes())
        assertNull(served.versionInk(pdf, "b")) // no payload on disk
        assertNull(served.versionInk("other", "a")) // not that file's version
        assertNull(served.versionInk(pdf, "nope"))
    }

    @Test fun `an unready file's versions are not served`() = runBlocking {
        t.db.localFiles().insert(
            LocalFileEntity(
                id = "pending", title = "P", titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.MANAGED,
                input = "", sourceUrl = null, location = null, folderId = null, sizeBytes = 1, mimeType = "application/pdf",
                thumbnailPath = null, addedAt = 0, status = IngestStatus.ACQUIRING, progress = null, error = null, kind = FileKind.PDF,
            ),
        )
        t.db.versions().insertVersion(FileVersionEntity("a", "pending", null, null, null, "PDF_INK", null, "Phone", 10, "versions/a.ink"))
        t.storage.resolve("versions/a.ink").apply { parentFile?.mkdirs() }.writeBytes(byteArrayOf(1))
        val served = app.stillwater.peer.server.LocalServedLibrary(
            t.library, androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, "me",
            versions = t.db.versions(), storage = t.storage,
        )
        assertNull(served.versionInk("pending", "a"))
    }
}
