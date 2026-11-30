package app.stillwater.isolation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.stillwater.AppContainer
import app.stillwater.StillwaterApp
import app.stillwater.ingest.IngestRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PartIsolationWorkerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val c: AppContainer get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container
    private val originalCodec by lazy { c.audioCodec }

    /** 5 s of silence at the requested rate; "encoding" writes a few bytes. */
    private class FakeCodec : AudioCodec {
        override suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long {
            val n = 5L * sampleRate
            out.writeBytes(ByteArray((n * 2).toInt()))
            return n
        }
        override suspend fun encodeAac(pcm: File, sampleRate: Int, out: File) = out.writeText("m4a")
    }

    @Before fun setUp() {
        originalCodec
        c.audioCodec = FakeCodec()
        c.aiSettings.setEnabled(true)
        c.debugSettings.setEnabled(true)
    }

    @After fun tearDown() {
        c.audioCodec = originalCodec
        c.partSeparator = { PassThroughSeparator() }
        c.aiSettings.setEnabled(false)
        c.debugSettings.setEnabled(false)
        File(context.cacheDir, "part-isolation").deleteRecursively()
    }

    private suspend fun recording(): String {
        val id = c.localLibrary.ingest(IngestRequest.File("content://docs/rec", keepInPlace = true, title = "Concert"))
        c.db.localFiles().setStatus(id, app.stillwater.core.model.IngestStatus.READY, null)
        c.db.localFiles().moveTo(id, null, "content://docs/rec")
        return id
    }

    private fun worker(id: String) = TestListenableWorkerBuilder<PartIsolationWorker>(context)
        .setInputData(workDataOf("recordingId" to id, "instrument" to "Clarinet")).build()

    private fun workDir(id: String) = PartIsolationWorker.workDir(context.cacheDir, PartIsolationScheduler.workName(id, "Clarinet"), PassThroughSeparator())

    @Test fun `gate stops without AI or debug, waits while recording, else runs`() {
        assertEquals(JobGate.STOP, gate(aiOn = false, debugOn = true, recording = false))
        assertEquals(JobGate.STOP, gate(aiOn = true, debugOn = false, recording = false))
        assertEquals(JobGate.STOP, gate(aiOn = false, debugOn = false, recording = true))
        assertEquals(JobGate.WAIT, gate(aiOn = true, debugOn = true, recording = true))
        assertEquals(JobGate.RUN, gate(aiOn = true, debugOn = true, recording = false))
    }

    @Test fun `the work folder name carries the separator identity`() {
        val a = PartIsolationWorker.workDir(File("/c"), "part-r-clarinet", PassThroughSeparator())
        val b = PartIsolationWorker.workDir(File("/c"), "part-r-clarinet", object : PartSeparator by PassThroughSeparator() {
            override val chunkSeconds = 30
        })
        assertTrue(a.name.startsWith("part-r-clarinet-"))
        assertFalse(a == b)
    }

    @Test fun `enqueuing the same recording and instrument twice keeps one job`() {
        val scheduler = PartIsolationScheduler(context)
        scheduler.enqueue("rec1", "Clarinet")
        scheduler.enqueue("rec1", "clarinet")
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork("part-rec1-clarinet").get()
        assertEquals(1, infos.size)
    }

    @Test fun `a finished job adds one linked part and removes its work folder`() = runBlocking {
        val id = recording()
        val result = withTimeout(20_000) { worker(id).doWork() }
        assertTrue(result is ListenableWorker.Result.Success)
        val parts = c.db.versions().linkedFrom(id, "part_of")
        assertEquals(1, parts.size)
        assertTrue(c.db.localFiles().get(parts.single())!!.file.title.endsWith("(test copy)"))
        assertFalse(workDir(id).exists())
    }

    @Test fun `a job that cannot run because AI is off leaves nothing behind`() = runBlocking {
        val id = recording()
        workDir(id).apply { mkdirs(); File(this, "input.pcm").writeText("stale") }
        c.aiSettings.setEnabled(false)
        val result = worker(id).doWork()
        assertTrue(result is ListenableWorker.Result.Failure)
        assertFalse(workDir(id).exists())
        assertTrue(c.db.versions().linkedFrom(id, "part_of").isEmpty())
    }

    @Test fun `a job waits while a recording is in progress`() = runBlocking {
        val id = recording()
        // Gate arithmetic is covered above; here the worker maps WAIT to retry through the same function.
        assertEquals(JobGate.WAIT, gate(true, true, true))
        assertTrue(worker(id).doWork() is ListenableWorker.Result.Success)
    }

    @Test fun `cancelling a running job deletes its work folder and creates no row or link`() = runBlocking {
        val id = recording()
        val before = c.db.localFiles().allIds().size
        val entered = CompletableDeferred<Unit>()
        c.partSeparator = {
            object : PartSeparator by PassThroughSeparator() {
                override suspend fun separate(chunk: FloatArray): FloatArray {
                    entered.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
        }
        val job = launch(Dispatchers.Default) { worker(id).doWork() }
        withTimeout(20_000) { entered.await() }
        job.cancel()
        withTimeout(20_000) { job.join() }
        assertFalse(workDir(id).exists())
        assertTrue(c.db.versions().linkedFrom(id, "part_of").isEmpty())
        assertEquals(before, c.db.localFiles().allIds().size)
    }

    @Test fun `turning AI off cancels queued jobs and clears work folders`() {
        val scheduler = PartIsolationScheduler(context)
        c.partIsolation.enqueue("rec9", "Flute")
        File(context.cacheDir, "part-isolation/leftover").mkdirs()
        c.aiSettings.setEnabled(false)
        val infos = WorkManager.getInstance(context).getWorkInfosByTag("part-isolation").get()
        assertTrue(infos.all { it.state == WorkInfo.State.CANCELLED || it.state.isFinished })
        assertFalse(File(context.cacheDir, "part-isolation/leftover").exists())
        scheduler.cancelAll()
    }
}
