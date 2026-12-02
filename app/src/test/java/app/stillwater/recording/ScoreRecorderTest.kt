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
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun `the live meter follows the recorder and clipping is kept and reported after the take`() = runBlocking {
        microphone.peaks.addAll(listOf(LevelReading(0.2f), LevelReading(1f), LevelReading(0.1f)))
        val fast = ScoreRecorder(microphone, lib.library, lib.storage, scope, clock = { 0L }, zone = ZoneOffset.UTC, meterIntervalMs = 5)
        fast.start(score, microphoneAllowed = true)
        withTimeout(5_000) { while (fast.meter.value?.clipped != true) delay(5) }
        delay(100)
        assertTrue(fast.meter.value!!.clipped) // still flagged after the signal fell back
        fast.stop(score.id)?.join()
        assertNull(fast.meter.value)
        assertEquals(true, fast.message.value?.text?.startsWith("This take clipped"))
    }

    @Test fun `a clipping warning that was seen is not repeated after the take`() = runBlocking {
        microphone.peaks.add(LevelReading(1f))
        val fast = ScoreRecorder(microphone, lib.library, lib.storage, scope, clock = { 0L }, zone = ZoneOffset.UTC, meterIntervalMs = 5)
        fast.start(score, microphoneAllowed = true)
        withTimeout(5_000) { while (fast.meter.value?.clipped != true) delay(5) }
        fast.acknowledgeClip()
        assertFalse(fast.meter.value!!.clipped)
        fast.stop(score.id)?.join()
        assertNull(fast.message.value)
    }

    @Test fun `starting a take stops the sound check`() = runBlocking {
        val input = object : LevelInput {
            override fun read(buffer: ShortArray): Int { Thread.sleep(5); return buffer.size }
            override fun close() {}
        }
        val checking = SoundCheck({ input }, scope, Dispatchers.Default)
        val withCheck = ScoreRecorder(microphone, lib.library, lib.storage, scope, clock = { 0L }, zone = ZoneOffset.UTC, soundCheck = checking)
        checking.start(null, true)
        assertTrue(checking.running)
        withCheck.start(score, microphoneAllowed = true)
        assertFalse(checking.running)
        withCheck.stop(score.id)?.join()
        Unit
    }

    private class FakeRecorder : Recorder {
        var output: File? = null
        var stops = 0

        val peaks = ArrayDeque<LevelReading>()

        override fun start(out: File) { output = out }

        override fun peak(): LevelReading? = peaks.removeFirstOrNull() ?: LevelReading(0f)

        override fun stop() {
            stops++
            checkNotNull(output).writeText("microphone bytes")
        }
    }
}
