package app.stillwater.peer

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.IngestScheduler
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.RoomIngestIndex
import app.stillwater.ingest.HttpLinkAcquirer
import app.stillwater.ingest.IngestPipeline
import app.stillwater.ingest.IngestRequest
import app.stillwater.ingest.FileProber
import app.stillwater.ingest.ProbeResult
import app.stillwater.peer.protocol.FolderDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.VideoDto
import app.stillwater.peer.server.FileMediaHandle
import app.stillwater.peer.server.LibraryServer
import app.stillwater.peer.server.MediaHandle
import app.stillwater.peer.server.ServedLibrary
import app.stillwater.source.OpenTarget
import app.stillwater.source.PeerLinks
import app.stillwater.source.RemotePeerSource
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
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

/** Device B serves; device A browses, streams and (explicitly) downloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeerStreamingIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bytes = ByteArray(500_000) { (it * 31 % 256).toByte() }
    private lateinit var server: LibraryServer
    private lateinit var db: StillwaterDatabase
    private lateinit var storage: LibraryStorage
    private lateinit var pipeline: IngestPipeline
    private lateinit var library: LocalLibrary
    private lateinit var peer: MutableStateFlow<PeerState?>
    private lateinit var source: RemotePeerSource
    private val http = OkHttpClient()

    @Before fun setUp() = runBlocking {
        val mediaFile = tmp.newFile("b-clip.mp4").apply { writeBytes(bytes) }
        val served = object : ServedLibrary {
            override suspend fun snapshot() = LibraryDto(
                "device-b",
                listOf(FolderDto(1, "Trips")),
                listOf(
                    VideoDto("clip", "Beach", folderId = 1, sizeBytes = bytes.size.toLong(), mimeType = "video/mp4", hasThumbnail = true),
                    VideoDto("other", "Garden", sizeBytes = 10, mimeType = "video/mp4"),
                ),
            )
            override suspend fun openMedia(videoId: String): MediaHandle? =
                if (videoId == "clip") FileMediaHandle(mediaFile, "video/mp4") else null
            override suspend fun thumbnail(videoId: String): File? = null
        }
        server = LibraryServer(served) { PeerInfoDto(1, "device-b", "Tablet") }
        val port = server.start()

        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java).build()
        storage = LibraryStorage(tmp.newFolder("a-lib"))
        val prober = object : FileProber {
            override suspend fun probe(location: MediaLocation, thumbnailOut: File) = ProbeResult(42_000, 1, 1, null, null, false, kind = FileKind.VIDEO)
        }
        pipeline = IngestPipeline(
            RoomIngestIndex(db), storage,
            mapOf(Origin.REMOTE_LINK to HttpLinkAcquirer(http, storage), Origin.LOCAL_FILE to HttpLinkAcquirer(http, storage)),
            FileKind.entries.associateWith { prober },
        )
        val scheduler = object : IngestScheduler {
            override fun enqueue(videoId: String, needsNetwork: Boolean) {}
            override fun cancel(videoId: String) {}
        }
        library = LocalLibrary(db, storage, pipeline, scheduler, FileKind.entries.associateWith { prober })

        peer = MutableStateFlow(PeerState("device-b", "Tablet", online = true, baseUrl = "http://127.0.0.1:$port"))
        source = RemotePeerSource("device-b", peer, db.remote(), http, scope)
    }

    @After fun tearDown() = runBlocking {
        scope.cancel()
        server.stop()
        db.close()
    }

    private fun <T> await(flow: Flow<T>, predicate: (T) -> Boolean): T =
        runBlocking { withTimeout(10_000) { flow.first(predicate) } }

    @Test fun `browse and stream a peer without copying anything locally`() = runBlocking {
        val cards = await(source.files(FolderFilter.All, "")) { it.size == 2 }
        val beach = cards.first { it.id == "clip" }
        assertEquals("http://127.0.0.1:${server.start()}/api/v1/videos/clip/thumbnail", beach.thumbnail)

        // Folder filtering and search run against the per-peer cache.
        assertEquals(listOf("Beach"), source.files(FolderFilter.InFolder(1), "").first().map { it.title })
        assertEquals(listOf("Garden"), source.files(FolderFilter.All, "gar").first().map { it.title })
        assertEquals(1, source.folders().first { it.total == 2 }.folders.single().videoCount)

        // Playback resolves to the peer's HTTP endpoint and supports range requests (seeking).
        val playback = source.open("clip") as OpenTarget.Video
        assertTrue(playback.uri.endsWith("/api/v1/videos/clip/stream"))
        http.newCall(Request.Builder().url(playback.uri).header("Range", "bytes=1000-1999").build()).execute().use { r ->
            assertEquals(206, r.code)
            assertArrayEquals(bytes.copyOfRange(1000, 2000), r.body.bytes())
        }

        // Locked default: viewing/browsing a remote source never creates a local copy.
        assertEquals(0, library.folderOverview().first().total)
    }

    @Test fun `explicit download goes through the shared pipeline and records stable provenance`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.isNotEmpty() }
        val p = source.open("clip") as OpenTarget.Video
        val provenance = PeerLinks.provenance("device-b", "clip")

        val id = library.ingest(IngestRequest.Link(p.uri, title = p.title, provenanceUrl = provenance))
        pipeline.process(id)

        val copy = library.copyOf(provenance).first()!!
        assertEquals(IngestStatus.READY, copy.status)
        assertEquals("Beach", copy.title)
        assertEquals(provenance, copy.sourceUrl) // no peer IP persisted
        val file = storage.resolve((copy.location as MediaLocation.Managed).relativePath)
        assertArrayEquals(bytes, file.readBytes())
        // Local and remote rows stay in separate lists.
        assertEquals(listOf("Beach"), library.videos(FolderFilter.All).first().map { it.title })
        assertEquals(2, source.files(FolderFilter.All, "").first().size)
    }

    @Test fun `offline peer lists nothing and cannot be played`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.isNotEmpty() }
        peer.value = peer.value!!.copy(online = false)
        assertTrue(await(source.files(FolderFilter.All, "")) { it.isEmpty() }.isEmpty())
        assertEquals(null, source.open("clip"))
    }
}
