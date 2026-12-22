package app.stillwater.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderNameException
import app.stillwater.data.local.IngestScheduler
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.RoomIngestIndex
import app.stillwater.ingest.Acquired
import app.stillwater.ingest.AcquireJob
import app.stillwater.ingest.IngestPipeline
import app.stillwater.ingest.IngestRequest
import app.stillwater.ingest.MediaAcquirer
import app.stillwater.ingest.FileProber
import app.stillwater.ingest.ProbeResult
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: StillwaterDatabase
    private lateinit var storage: LibraryStorage
    private lateinit var pipeline: IngestPipeline
    private lateinit var library: LocalLibrary
    private val enqueued = mutableListOf<String>()
    private val networkNeeded = mutableMapOf<String, Boolean>()
    private val released = mutableListOf<String>()

    private val acquirer = object : MediaAcquirer {
        override suspend fun acquire(job: AcquireJob, onProgress: suspend (Float?) -> Unit): Acquired {
            if (job.storageMode == StorageMode.REFERENCE) return Acquired(MediaLocation.Reference(job.input), 5, null, null)
            storage.tempFile(job.videoId).writeText("bytes")
            return Acquired(MediaLocation.Managed(storage.commitTemp(job.videoId, job.folderId, "mp4")), 5, "video/mp4", null)
        }
    }
    private val prober = object : FileProber {
        override suspend fun probe(location: MediaLocation, thumbnailOut: File) = ProbeResult(1000, 1, 1, null, null, false, kind = FileKind.VIDEO)
    }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java)
            .allowMainThreadQueries().build()
        storage = LibraryStorage(tmp.root)
        pipeline = IngestPipeline(
            RoomIngestIndex(db), storage,
            mapOf(Origin.REMOTE_LINK to acquirer, Origin.LOCAL_FILE to acquirer), FileKind.entries.associateWith { prober },
        )
        val scheduler = object : IngestScheduler {
            override fun enqueue(videoId: String, needsNetwork: Boolean) { enqueued += videoId; networkNeeded[videoId] = needsNetwork }
            override fun cancel(videoId: String) {}
        }
        library = LocalLibrary(db, storage, pipeline, scheduler, FileKind.entries.associateWith { prober }, releaseReference = { released += it })
    }

    @After fun tearDown() = db.close()

    private suspend fun ingestReady(request: IngestRequest): String =
        library.ingest(request).also { pipeline.process(it) }

    @Test fun `ingest writes a pending row immediately and schedules processing`() = runTest {
        val id = library.ingest(IngestRequest.Link("https://h/a.mp4"))
        assertEquals(listOf(id), enqueued)
        assertEquals(IngestStatus.PENDING, library.get(id)!!.status)
        pipeline.process(id)
        val v = library.get(id)!!
        assertEquals(IngestStatus.READY, v.status)
        assertEquals(1000L, v.video?.durationMs)
    }

    @Test fun `downloads need the network, file copies don't`() = runTest {
        val link = library.ingest(IngestRequest.Link("https://h/a.mp4"))
        val file = library.ingest(IngestRequest.File("content://docs/1", keepInPlace = false))
        assertEquals(true, networkNeeded[link])
        assertEquals(false, networkNeeded[file])
        db.localFiles().markFailed(file, "x")
        library.retry(file)
        assertEquals(false, networkNeeded[file]) // a retry keeps the right constraint
    }

    @Test fun `folder filters and search are scoped correctly`() = runTest {
        val trips = library.createFolder("Trips")
        ingestReady(IngestRequest.Link("https://h/beach_day.mp4", folderId = trips))
        ingestReady(IngestRequest.Link("https://h/beach_night.mp4"))
        ingestReady(IngestRequest.Link("https://h/100%_real.mp4"))

        assertEquals(3, library.videos(FolderFilter.All).first().size)
        assertEquals(listOf("beach day"), library.videos(FolderFilter.InFolder(trips)).first().map { it.title })
        assertEquals(2, library.videos(FolderFilter.Unsorted).first().size)
        assertEquals(2, library.videos(FolderFilter.All, "beach").first().size)
        // LIKE wildcards in the query are matched literally.
        assertEquals(listOf("100% real"), library.videos(FolderFilter.All, "%").first().map { it.title })

        val overview = library.folderOverview().first()
        assertEquals(3, overview.total)
        assertEquals(2, overview.unsorted)
        assertEquals(1, overview.folders.single().videoCount)
    }

    @Test fun `moving a managed video moves its file on disk`() = runTest {
        val a = library.createFolder("A")
        val id = ingestReady(IngestRequest.Link("https://h/x.mp4"))
        val before = (library.get(id)!!.location as MediaLocation.Managed).relativePath
        assertEquals("library/unsorted/$id.mp4", before)

        library.moveVideo(id, a)
        val after = (library.get(id)!!.location as MediaLocation.Managed).relativePath
        assertEquals("library/f$a/$id.mp4", after)
        assertTrue(File(tmp.root, after).exists())
        assertFalse(File(tmp.root, before).exists())
    }

    @Test fun `deleting a folder keeps its videos in unsorted`() = runTest {
        val a = library.createFolder("A")
        val id = ingestReady(IngestRequest.Link("https://h/x.mp4", folderId = a))
        library.deleteFolder(a)
        val v = library.get(id)!!
        assertNull(v.folderId)
        assertTrue(File(tmp.root, (v.location as MediaLocation.Managed).relativePath).exists())
    }

    @Test fun `delete removes managed bytes but only releases referenced files`() = runTest {
        val managed = ingestReady(IngestRequest.Link("https://h/x.mp4"))
        val ref = ingestReady(IngestRequest.File("content://docs/1", keepInPlace = true))
        val path = (library.get(managed)!!.location as MediaLocation.Managed).relativePath

        library.deleteVideo(managed)
        library.deleteVideo(ref)
        assertFalse(File(tmp.root, path).exists())
        assertNull(library.get(managed))
        assertEquals(listOf("content://docs/1"), released)
    }

    @Test fun `download queue - pause, resume, retry all, clear failed`() = runTest {
        val queued = library.ingest(IngestRequest.Link("https://h/queued.mp4"))
        val done = ingestReady(IngestRequest.Link("https://h/done.mp4"))
        val failed = library.ingest(IngestRequest.Link("https://h/bad.mp4"))
        db.localFiles().markFailed(failed, "404")

        assertEquals(setOf(queued, failed), library.downloads().first().map { it.id }.toSet())

        library.pause(queued)
        assertEquals(IngestStatus.PAUSED, library.get(queued)!!.status)
        library.pause(done) // ready items can't be paused
        assertEquals(IngestStatus.READY, library.get(done)!!.status)
        enqueued.clear()
        library.resume(queued)
        assertEquals(IngestStatus.PENDING, library.get(queued)!!.status)
        assertEquals(listOf(queued), enqueued)

        library.retryAllFailed()
        assertEquals(IngestStatus.PENDING, library.get(failed)!!.status)
        db.localFiles().markFailed(failed, "404")
        library.clearFailed()
        assertEquals(null, library.get(failed))
    }

    @Test fun `folder names are trimmed and unique case-insensitively`() = runTest {
        library.createFolder("  Home   Videos ")
        assertEquals("Home Videos", library.folderOverview().first().folders.single().name)
        val dup = runCatching { library.createFolder("home videos") }.exceptionOrNull()
        assertTrue(dup is FolderNameException)
        assertTrue(runCatching { library.createFolder("   ") }.exceptionOrNull() is FolderNameException)
    }

    @Test fun `a part is copied in, titled after its recording and linked part_of`() = runTest {
        val folder = library.createFolder("Rehearsals")
        val recording = ingestReady(IngestRequest.File("content://docs/rec", keepInPlace = false, folderId = folder, title = "Concert"))
        val m4a = tmp.newFile("clarinet.m4a").apply { writeText("audio") }

        val part = library.addPart(recording, m4a, "clarinet")
        pipeline.process(part)

        val row = db.localFiles().get(part)!!.file
        assertEquals("Concert \u2014 clarinet", row.title)
        assertEquals(folder, row.folderId)
        assertEquals(StorageMode.MANAGED, row.storageMode)
        assertEquals(listOf(part), db.versions().linkedFrom(recording, "part_of"))
    }

    @Test fun `adding a part leaves a linked recording's location unchanged`() = runTest {
        val recording = ingestReady(IngestRequest.File("content://docs/rec", keepInPlace = true, title = "Concert"))
        val before = db.localFiles().get(recording)!!.file.location
        val m4a = tmp.newFile("flute.m4a").apply { writeText("audio") }

        pipeline.process(library.addPart(recording, m4a, "flute"))

        assertEquals("content://docs/rec", before)
        assertEquals(before, db.localFiles().get(recording)!!.file.location)
        assertEquals(StorageMode.REFERENCE, db.localFiles().get(recording)!!.file.storageMode)
    }

    @Test fun `a score's recordings list their parts beneath them`() = runTest {
        val score = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        val recording = ingestReady(IngestRequest.File("content://docs/rec", keepInPlace = false, title = "Rec"))
        db.versions().link(app.stillwater.versions.FileLinkEntity(recording, score, "recording_of"))
        val part = library.addPart(recording, tmp.newFile("oboe.m4a").apply { writeText("a") }, "oboe")
        pipeline.process(part)

        val entries = db.versions().observeRecordings(score).first()

        assertEquals(
            listOf(
                app.stillwater.versions.ScoreRecordingEntry(recording, "Rec", null),
                app.stillwater.versions.ScoreRecordingEntry(part, "Rec \u2014 oboe", recording),
            ),
            entries,
        )
    }

    @Test fun `a MusicXML draft is saved in the score's folder and linked to it`() = runTest {
        val score = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        val draft = library.addMusicXml(score, "<score-partwise version=\"4.0\"/>", "Score (MusicXML)", folderId = null)
        pipeline.process(draft)
        assertEquals(listOf(draft), db.versions().linkedFrom(score, "musicxml_of"))
        val row = db.localFiles().get(draft)!!.file
        assertEquals("Score (MusicXML)", row.title)
        assertEquals(StorageMode.MANAGED, row.storageMode)
        assertTrue("the staged copy is removed once ingested",
            java.io.File(tmp.root, "recordings-pending").listFiles().orEmpty().none { it.extension == "musicxml" })
    }

    @Test fun `a saved draft is ready to open once it is in the library`() = runTest {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = app.stillwater.ai.AiSettings(context)
        val conversions = app.stillwater.score.ScoreConversions(app.stillwater.ai.AiClient(settings) { error("unused") }, db.ai(), library)
        val draft = library.addMusicXml(null, "<score-partwise version=\"4.0\"/>", "Etude (MusicXML)", folderId = null)
        assertFalse("not ready until the ingest job has run", conversions.awaitReady(draft, timeoutMs = 50))
        pipeline.process(draft)
        assertTrue(conversions.awaitReady(draft))
        assertEquals("MusicXML is always sheet music, and processing keeps it",
            app.stillwater.core.model.ContentRole.SHEET_MUSIC, library.get(draft)!!.role)
    }

    @Test fun `a conversion resumed before or after import keeps a single linked result`() = runTest {
        val original = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        val xml = "<score-partwise version=\"4.0\"/>"
        val id = "conversion-result"
        repeat(2) { assertEquals(id, library.addMusicXml(original, xml, "Score (MusicXML)", null, id)) }
        pipeline.process(id)
        assertEquals(id, library.addMusicXml(original, xml, "Score (MusicXML)", null, id))
        assertEquals(listOf(id), db.versions().linkedFrom(original, "musicxml_of"))
        assertEquals(IngestStatus.READY, library.get(id)?.status)
    }

    private val made = app.stillwater.score.ScoreProvenance(app.stillwater.score.ScorePipeline.VERSION, "3.4.0", "vision-1", 0, 2, 7)

    @Test fun `a conversion records how it was made, and an earlier one stays unknown`() = runTest {
        val old = ingestReady(IngestRequest.File("content://docs/old.pdf", keepInPlace = false, title = "Old"))
        val new = ingestReady(IngestRequest.File("content://docs/new.pdf", keepInPlace = false, title = "New"))
        val plain = ingestReady(IngestRequest.File("content://docs/plain.pdf", keepInPlace = false, title = "Plain"))
        val xml = "<score-partwise version=\"4.0\"/>"
        pipeline.process(library.addMusicXml(old, xml, "Old (MusicXML)", null))
        repeat(2) { library.addMusicXml(new, xml, "New (MusicXML)", null, "result", made) }
        assertEquals("not listed until it is ready", null, library.scoreProcessing().first()[new])
        pipeline.process("result")

        val all = library.scoreProcessing().first()
        assertEquals(app.stillwater.score.ProcessingStatus.UNKNOWN, all.getValue(old).status)
        assertEquals(null, all.getValue(old).provenance)
        assertEquals(app.stillwater.score.ProcessingStatus.CURRENT, all.getValue(new).status)
        assertEquals(made, all.getValue(new).provenance)
        assertEquals("result", all.getValue(new).musicXmlId)
        assertEquals(null, all[plain])
    }

    @Test fun `converting again describes the newest result and keeps the earlier one`() = runTest {
        val score = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        val xml = "<score-partwise version=\"4.0\"/>"
        for ((id, version) in listOf("first" to 0, "second" to app.stillwater.score.ScorePipeline.VERSION)) {
            library.addMusicXml(score, xml, id, null, id, made.copy(pipelineVersion = version))
            pipeline.process(id)
            db.openHelper.writableDatabase.execSQL("UPDATE local_files SET addedAt = ? WHERE id = ?", arrayOf<Any>(if (id == "first") 1 else 2, id))
        }
        // A third attempt that never finishes importing changes nothing.
        library.addMusicXml(score, xml, "third", null, "third", made)
        db.localFiles().setStatus("third", IngestStatus.FAILED, null)

        val shown = library.scoreProcessing().first().getValue(score)
        assertEquals("second", shown.musicXmlId)
        assertEquals(score, shown.sourceId)
        assertEquals(IngestStatus.READY, library.get("first")?.status)
    }

    @Test fun `a result whose original was deleted is described on its own`() = runTest {
        val score = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        library.addMusicXml(score, "<score-partwise version=\"4.0\"/>", "Score (MusicXML)", null, "result", made)
        pipeline.process("result")
        library.deleteVideo(score)
        val shown = library.scoreProcessing().first()
        assertEquals(setOf("result"), shown.keys)
        assertEquals(null, shown.getValue("result").sourceId)
        library.deleteVideo("result")
        assertTrue(library.scoreProcessing().first().isEmpty())
    }

    @Test fun `a transcript is a note linked to its recording and listed beneath it`() = runTest {
        val score = ingestReady(IngestRequest.File("content://docs/score.pdf", keepInPlace = false, title = "Score"))
        val recording = ingestReady(IngestRequest.File("content://docs/rec", keepInPlace = false, title = "Rec"))
        db.versions().link(app.stillwater.versions.FileLinkEntity(recording, score, "recording_of"))
        val note = library.addTranscript(recording, "# Rec \u2014 transcript\n\n[00:01] Hi.\n", "Rec \u2014 transcript")
        pipeline.process(note)

        assertEquals(listOf(note), db.versions().linkedFrom(recording, "transcript_of"))
        val row = db.localFiles().get(note)!!.file
        assertEquals(StorageMode.MANAGED, row.storageMode)
        assertEquals(
            listOf(
                app.stillwater.versions.ScoreRecordingEntry(recording, "Rec", null),
                app.stillwater.versions.ScoreRecordingEntry(note, "Rec \u2014 transcript", recording),
            ),
            db.versions().observeRecordings(score).first(),
        )
    }
}
