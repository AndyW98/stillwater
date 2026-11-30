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
        c.partSeparator = { PassThroughSeparator() }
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

    private fun workDir(id: String) = PartIsolationWorker.workDir(context.cacheDir, PartIsolationScheduler.workName(id, "Clarinet"), c.partSeparator())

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
        // The ingest job copies the staged file later; it must still be there, and end up managed and READY.
        // (the test WorkManager runs the enqueued IngestWorker itself; wait for it rather than racing it)
        withTimeout(20_000) {
            while (c.db.localFiles().get(parts.single())!!.file.status.let { it != app.stillwater.core.model.IngestStatus.READY && it != app.stillwater.core.model.IngestStatus.FAILED }) {
                kotlinx.coroutines.delay(50)
            }
        }
        val row = c.db.localFiles().get(parts.single())!!.file
        assertEquals(row.error, app.stillwater.core.model.IngestStatus.READY, row.status)
        assertEquals(app.stillwater.core.model.StorageMode.MANAGED, row.storageMode)
        assertTrue(c.storage.resolve(row.location!!).exists())
        assertTrue(c.storage.newRecordingInput().parentFile!!.listFiles { f -> f.extension == "m4a" && f.length() > 0 }.isNullOrEmpty())
    }

    @Test fun `without a set-up model the job fails cleanly and adds no part`() = runBlocking {
        val id = recording()
        c.modelStore.delete(UseCase.ISOLATE_PART)
        c.partSeparator = c::modelPartSeparator
        val before = c.db.localFiles().allIds().size
        val result = worker(id).doWork()
        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals(SET_UP_ISOLATE_PART, (result as ListenableWorker.Result.Failure).outputData.getString(PartIsolationWorker.KEY_ERROR))
        assertTrue(c.db.versions().linkedFrom(id, "part_of").isEmpty())
        assertEquals(before, c.db.localFiles().allIds().size)
    }

    @Test fun `with a model in place the container hands out the real separator`() = runBlocking {
        val picked = File(context.cacheDir, "picked.gguf").apply { writeBytes("GGUF".toByteArray() + ByteArray(16)) }
        try {
            assertEquals(null, c.modelStore.useCustom(UseCase.ISOLATE_PART, android.net.Uri.fromFile(picked).toString()))
            val separator = c.modelPartSeparator()
            assertTrue(separator is GgufStemSeparator)
            assertFalse(separator.isPlaceholder)
        } finally {
            c.modelStore.delete(UseCase.ISOLATE_PART)
            picked.delete()
        }
    }

    @Test fun `the separator is closed once when the job ends, whether it worked or failed`() = runBlocking {
        val id = recording()
        var closed = 0
        var fail = false
        c.partSeparator = {
            object : PartSeparator by PassThroughSeparator() {
                override suspend fun separate(chunk: FloatArray): FloatArray =
                    if (fail) throw java.io.IOException("model broke") else chunk
                override fun close() { closed++ }
            }
        }
        assertTrue(withTimeout(20_000) { worker(id).doWork() } is ListenableWorker.Result.Success)
        assertEquals(1, closed)
        fail = true
        assertTrue(withTimeout(20_000) { worker(id).doWork() } is ListenableWorker.Result.Failure)
        assertEquals(2, closed)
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
        val w = worker(id)
        val job = launch(Dispatchers.Default) { w.doWork() }
        withTimeout(20_000) { entered.await() }
        w.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP)
        job.cancel()
        withTimeout(20_000) { job.join() }
        assertFalse(workDir(id).exists())
        assertTrue(c.db.versions().linkedFrom(id, "part_of").isEmpty())
        assertEquals(before, c.db.localFiles().allIds().size)
    }

    @Test fun `a system stop keeps the work folder so the retry can resume`() = runBlocking {
        val id = recording()
        val entered = CompletableDeferred<Unit>()
        c.partSeparator = {
            object : PartSeparator by PassThroughSeparator() {
                override suspend fun separate(chunk: FloatArray): FloatArray {
                    entered.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
        }
        val w = worker(id)
        val job = launch(Dispatchers.Default) { w.doWork() }
        withTimeout(20_000) { entered.await() }
        w.stop(WorkInfo.STOP_REASON_PREEMPT)
        job.cancel()
        withTimeout(20_000) { job.join() }
        assertTrue(File(workDir(id), "input.pcm").exists())
        assertTrue(c.db.versions().linkedFrom(id, "part_of").isEmpty())
    }

    @Test fun `only an app cancellation deletes the work folder`() {
        assertTrue(shouldDeleteWorkFolder(cancelledByApp = true))
        assertFalse(shouldDeleteWorkFolder(cancelledByApp = false))
    }

    @Test fun `turning AI off cancels queued jobs and clears work folders`() {
        // An initial delay holds the job ENQUEUED so only the AI switch can end it.
        val req = androidx.work.OneTimeWorkRequestBuilder<PartIsolationWorker>()
            .setInputData(workDataOf("recordingId" to "rec9", "instrument" to "Flute"))
            .setInitialDelay(1, java.util.concurrent.TimeUnit.DAYS)
            .addTag(PartIsolationScheduler.TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("part-rec9-flute", androidx.work.ExistingWorkPolicy.KEEP, req)
        File(context.cacheDir, "part-isolation/leftover").mkdirs()
        val before = WorkManager.getInstance(context).getWorkInfosByTag("part-isolation").get()
        assertTrue(before.isNotEmpty())
        assertTrue(before.all { it.state == WorkInfo.State.ENQUEUED })

        c.aiSettings.setEnabled(false)

        val after = WorkManager.getInstance(context).getWorkInfosByTag("part-isolation").get()
        assertTrue(after.isNotEmpty())
        assertTrue(after.all { it.state == WorkInfo.State.CANCELLED })
        assertFalse(File(context.cacheDir, "part-isolation/leftover").exists())
    }
}
