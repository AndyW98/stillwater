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
import app.stillwater.peer.protocol.FileDto
import app.stillwater.peer.protocol.FolderDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.VideoDto
import app.stillwater.peer.protocol.VersionDto
import app.stillwater.peer.server.FileMediaHandle
import app.stillwater.peer.server.LibraryServer
import app.stillwater.peer.server.MediaHandle
import app.stillwater.peer.server.ServedLibrary
import app.stillwater.source.LocalLibrarySource
import app.stillwater.source.OpenTarget
import app.stillwater.source.PeerLinks
import app.stillwater.source.PeerViewCache
import app.stillwater.source.RemotePeerSource
import app.stillwater.source.SourceEntry
import app.stillwater.source.SourceRegistry
import app.stillwater.versions.InkLayer
import app.stillwater.versions.InkStore
import app.stillwater.versions.PeerVersions
import java.io.InputStream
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
    private lateinit var playback: app.stillwater.playback.PlaybackStore
    /** False: device B is an older Stillwater that only lists `videos`. */
    @Volatile private var typed = true
    private val scoreHash = "a".repeat(64)
    private val pdfBytes = "%PDF-1.4 three pages".toByteArray() + ByteArray(20_000) { it.toByte() }

    @Before fun setUp() = runBlocking {
        val mediaFile = tmp.newFile("b-clip.mp4").apply { writeBytes(bytes) }
        val pdfFile = tmp.newFile("b-score.pdf").apply { writeBytes(pdfBytes) }
        val notesFile = tmp.newFile("b-notes.txt").apply { writeText("shopping list") }
        val inkFile = tmp.newFile("score.ink").apply { writeText("sample VERSION 2 payload") }
        val served = object : ServedLibrary {
            override suspend fun snapshot(): LibraryDto {
                val videos = listOf(
                    VideoDto("clip", "Beach", folderId = 1, sizeBytes = bytes.size.toLong(), mimeType = "video/mp4", hasThumbnail = true),
                    VideoDto("other", "Garden", sizeBytes = 10, mimeType = "video/mp4"),
                )
                val files = videos.map {
                    FileDto(it.id, it.title, "VIDEO", it.folderId, it.sizeBytes, it.mimeType, hasThumbnail = it.hasThumbnail)
                } + listOf(
                    FileDto("score", "Score", "PDF", sizeBytes = pdfBytes.size.toLong(), mimeType = "application/pdf", hasThumbnail = true, pageCount = 3,
                        sha256 = scoreHash, versions = listOf(VersionDto("rehearsal", name = "Rehearsal",
                            deviceName = "Tablet", createdAt = 12, kind = "PDF_INK"))),
                    FileDto("notes", "Notes", "OTHER", sizeBytes = 13, mimeType = "text/plain"),
                )
                return LibraryDto("device-b", listOf(FolderDto(1, "Trips")), videos, if (typed) files else emptyList())
            }
            override suspend fun openMedia(videoId: String): MediaHandle? =
                if (videoId == "clip") FileMediaHandle(mediaFile, "video/mp4") else null
            override suspend fun thumbnail(videoId: String): File? = null
            override suspend fun versionInk(fileId: String, versionId: String): File? =
                inkFile.takeIf { fileId == "score" && versionId == "rehearsal" }
            // Generic types on purpose: the download must still keep each file's kind.
            override suspend fun openFile(id: String): MediaHandle? = when (id) {
                "clip" -> FileMediaHandle(mediaFile, "application/octet-stream")
                "score" -> FileMediaHandle(pdfFile, "application/octet-stream")
                "notes" -> FileMediaHandle(notesFile, null)
                else -> null
            }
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
        playback = app.stillwater.playback.PlaybackStore(db.playback())
        source = RemotePeerSource("device-b", peer, db.remote(), http, scope, playback = playback)
    }

    @After fun tearDown() = runBlocking {
        scope.cancel()
        server.stop()
        db.close()
    }

    private fun <T> await(flow: Flow<T>, predicate: (T) -> Boolean): T =
        runBlocking { withTimeout(10_000) { flow.first(predicate) } }

    private suspend fun localRows(): Int = kotlinx.coroutines.withContext(Dispatchers.IO) {
        db.query("SELECT COUNT(*) FROM local_files", null).use { it.moveToFirst(); it.getInt(0) }
    }

    @Test fun `browse and stream a peer without copying anything locally`() = runBlocking {
        typed = false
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

    @Test fun `version metadata stays remote and the ink payload streams without a local file`() = runBlocking {
        val registry = SourceRegistry(LocalLibrarySource(library)) { "Phone" }
        registry.setRemote(listOf(SourceEntry(source.id, "Tablet", true) to source))
        val ink = object : InkStore<String> {
            override fun load(path: File): InkLayer<String> = error("Peer ink cannot use a local file")
            override fun save(path: File, layer: InkLayer<String>) = error("Peer ink cannot be copied")
            override fun decode(input: InputStream) = InkLayer(mapOf(0 to listOf(input.readBytes().decodeToString())))
        }
        val versions = PeerVersions(db.versions(), storage, { registry }, ink)
        val version = await(versions.observe(scoreHash)) { it.isNotEmpty() }.single()
        assertEquals("rehearsal", version.id)
        assertEquals("device-b", version.peerId)
        assertEquals("score", version.remoteFileId)
        assertEquals("sample VERSION 2 payload", versions.load(version).strokes[0]?.single())
        assertEquals("rehearsal", db.versions().remoteVersionsOf("device-b", "score").single().versionId)
        assertTrue(db.versions().allVersions().isEmpty())
        assertTrue(!File(storage.root, "versions").exists())
        assertEquals(0, localRows())
    }

    @Test fun `explicit download goes through the shared pipeline and records stable provenance`() = runBlocking {
        typed = false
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

    @Test fun `an older peer's videos download from the videos route`() = runBlocking {
        typed = false
        await(source.files(FolderFilter.All, "")) { it.size == 2 }
        val req = source.downloadRequest("clip")!!
        assertTrue(req.url.endsWith("/api/v1/videos/clip/stream"))
        assertEquals(FileKind.VIDEO, req.expectedKind)
    }

    @Test fun `a typed peer lists every kind and opens a PDF from the files route`() = runBlocking {
        val cards = await(source.files(FolderFilter.All, "")) { it.size == 4 }
        val score = cards.first { it.id == "score" }
        assertEquals(FileKind.PDF, score.kind)
        assertEquals(3, score.pageCount)
        assertEquals(1, score.versionCount)
        assertTrue((score.thumbnail as String).endsWith("/api/v1/files/score/thumbnail"))
        assertEquals(FileKind.OTHER, cards.first { it.id == "notes" }.kind)
        // Videos keep the routes every Stillwater version serves.
        assertTrue((cards.first { it.id == "clip" }.thumbnail as String).endsWith("/api/v1/videos/clip/thumbnail"))

        val pdf = source.open("score") as OpenTarget.Pdf
        assertTrue(pdf.uri.endsWith("/api/v1/files/score/stream"))
        assertTrue(pdf.isRemote)
        assertEquals(0, pdf.lastPage)
        assertEquals(OpenTarget.DownloadOnly, source.open("notes"))
    }

    @Test fun `a peer PDF reopens at the page it was left on`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.size == 4 }
        playback.save(app.stillwater.playback.PlaybackKeys.peer("device-b", "score"), 2, null)
        assertEquals(2, (source.open("score") as OpenTarget.Pdf).lastPage)
    }

    @Test fun `viewing a peer PDF never adds it to this device's library`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.size == 4 }
        val pdf = source.open("score") as OpenTarget.Pdf
        val cache = PeerViewCache(tmp.newFolder("peer-view"), http)
        val copy = cache.fetch(pdf.uri, "view-1") {}
        assertArrayEquals(pdfBytes, copy.readBytes())
        cache.release("view-1")
        assertEquals(false, copy.exists())
        assertEquals(0, localRows())
    }

    @Test fun `downloading a peer PDF or other file keeps its kind despite a generic type`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.size == 4 }
        for ((id, kind) in listOf("score" to FileKind.PDF, "notes" to FileKind.OTHER, "clip" to FileKind.VIDEO)) {
            val req = source.downloadRequest(id)!!
            assertTrue(req.url.endsWith("/api/v1/files/$id/stream"))
            assertEquals(PeerLinks.provenance("device-b", id), req.provenanceUrl)
            val localId = library.ingest(req)
            assertEquals(kind, library.get(localId)!!.kind) // pending rows show their kind already
            pipeline.process(localId)
            val copy = library.copyOf(PeerLinks.provenance("device-b", id)).first()!!
            assertEquals(IngestStatus.READY, copy.status)
            assertEquals(kind, copy.kind)
        }
        val score = library.copyOf(PeerLinks.provenance("device-b", "score")).first()!!
        assertTrue((score.location as MediaLocation.Managed).relativePath.endsWith(".pdf"))
        assertEquals("application/pdf", score.mimeType)
        assertEquals("Score", score.title)
    }

    @Test fun `nothing is downloadable from an offline peer`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.isNotEmpty() }
        peer.value = peer.value!!.copy(online = false)
        assertEquals(null, source.downloadRequest("score"))
    }

    @Test fun `offline peer lists nothing and cannot be played`() = runBlocking {
        await(source.files(FolderFilter.All, "")) { it.isNotEmpty() }
        peer.value = peer.value!!.copy(online = false)
        assertTrue(await(source.files(FolderFilter.All, "")) { it.isEmpty() }.isEmpty())
        assertEquals(null, source.open("clip"))
    }
}
