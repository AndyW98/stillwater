package app.stillwater.recording

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.StorageMode
import app.stillwater.data.local.LocalFile
import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class ScoreRecorderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var lib: TestLibrary
    private lateinit var score: LocalFile
    private lateinit var recorder: ScoreRecorder
    private val microphone = FakeRecorder()

    @Before fun setup() = runBlocking {
        lib = TestLibrary(tmp.newFolder("library"))
        val folder = lib.library.createFolder("Scores")
        val id = lib.add(IngestRequest.File("file:///Concert.pdf", keepInPlace = false, folderId = folder))
        score = checkNotNull(lib.library.get(id))
        recorder = ScoreRecorder(microphone, lib.library, lib.storage, scope, clock = { 0L }, zone = ZoneOffset.UTC)
    }

    @After fun tearDown() {
        scope.cancel()
        lib.close()
    }

    @Test fun `stopping records one library copy in the score folder and links it`() = runBlocking {
        recorder.start(score, microphoneAllowed = true)
        assertEquals(score.id, recorder.state.value?.scoreId)
        recorder.stop(score.id)?.join()
        assertNull(recorder.state.value)
        assertEquals(1, microphone.stops)

        val rows = lib.db.versions().linkedFrom(score.id, "recording_of")
        val recording = checkNotNull(lib.library.get(rows.single()))
        assertEquals(score.folderId, recording.folderId)
        assertEquals("${score.title} — recording 1970-01-01 00:00", recording.title)
        assertEquals(StorageMode.MANAGED, recording.storageMode)
        assertEquals(FileKind.VIDEO, recording.kind) // the same kind as its isolated parts
        assertTrue(microphone.output!!.isFile)
        lib.pipeline.process(recording.id)
        assertEquals(IngestStatus.READY, lib.library.get(recording.id)?.status)
        assertFalse(microphone.output!!.exists())
    }

    @Test fun `leaving only stops the recording belonging to this reader and repeated stops save once`() = runBlocking {
        recorder.start(score, microphoneAllowed = true)
        assertNull(recorder.stop("different-score"))
        assertEquals(score.id, recorder.state.value?.scoreId)
        recorder.stop(score.id)?.join()
        assertNull(recorder.stop(score.id))
        assertEquals(1, microphone.stops)
        assertEquals(1, lib.db.versions().linkedFrom(score.id, "recording_of").size)
    }

    @Test fun `denied microphone permission says what to do and saves nothing`() = runBlocking {
        recorder.start(score, microphoneAllowed = false)
        assertEquals("Allow the microphone to record", recorder.message.value?.text)
        assertNull(recorder.state.value)
        assertNull(microphone.output)
        assertTrue(lib.db.versions().linkedFrom(score.id, "recording_of").isEmpty())
        assertEquals(listOf(score.id), lib.db.localFiles().allIds())
    }

    private class FakeRecorder : Recorder {
        var output: File? = null
        var stops = 0

        override fun start(out: File) { output = out }

        override fun stop() {
            stops++
            checkNotNull(output).writeText("microphone bytes")
        }
    }
}
