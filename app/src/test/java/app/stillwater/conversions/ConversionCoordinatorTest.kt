package app.stillwater.conversions

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.data.db.StillwaterDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shared conversion queue (#122), with a fake runner standing in for WorkManager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversionCoordinatorTest {
    private lateinit var db: StillwaterDatabase
    private lateinit var dao: ConversionJobDao
    private val runner = FakeRunner()
    private val facts = FakeFacts()
    private var now = 1_000L
    private var ids = 0
    private lateinit var queue: ConversionCoordinator

    private val connection = ApprovedConnection("vision", "fingerprint", "Vision (model)")

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java)
            .allowMainThreadQueries().build()
        dao = db.conversions()
        queue = coordinator()
    }

    @After fun tearDown() = db.close()

    private fun coordinator(max: Int = 1) = ConversionCoordinator(
        dao, runner, facts, maxConcurrent = max, keepHistory = 200, clock = { now++ },
        newId = { "00000000-0000-0000-0000-%012d".format(++ids) },
    )

    private fun item(source: String, pages: Int = 3) = ConversionItem(source, "Score $source", 0, pages)

    private fun request(vararg sources: String, approved: Boolean = true, rescan: Boolean = false) = ConversionRequest(
        sources.map { item(it) }, connection, costApproved = approved, origin = ConversionRequest.ORIGIN_SELECTION,
        rescan = rescan,
    )

    private suspend fun jobs() = dao.observeJobs().first()
    private suspend fun jobFor(source: String) = jobs().last { it.sourceId == source }

    @Test fun `a single score is queued, started and completed through the runner`() = runBlocking {
        val result = queue.submit(request("a"))
        assertEquals(listOf("a"), result.queued)
        val job = jobFor("a")
        assertEquals(listOf(job.id), runner.started)
        assertFalse(runner.quiet.single())
        assertTrue(job.dispatched)

        queue.applyUpdate(RunnerUpdate.Running(job.id, 40, saving = false))
        assertEquals(ConversionState.RUNNING, jobFor("a").state)
        assertEquals(40, jobFor("a").progress)

        queue.applyUpdate(RunnerUpdate.Completed(job.id, "result-a", 12, listOf("Check bar 3")))
        val done = jobFor("a")
        assertEquals(ConversionState.COMPLETED, done.state)
        assertEquals("result-a", done.resultFileId)
        assertEquals("Check bar 3", done.warnings)
    }

    @Test fun `a batch runs one conversion at a time in the selected order and quietly`() = runBlocking {
        queue.submit(request("a", "b", "c"))
        val (a, b, c) = listOf("a", "b", "c").map { jobFor(it) }
        assertEquals(listOf(a.id), runner.started)
        assertTrue(runner.quiet.single())
        assertEquals(ConversionState.QUEUED, b.state)
        assertFalse(b.dispatched)

        queue.applyUpdate(RunnerUpdate.Completed(a.id, "ra", 1, emptyList()))
        assertEquals(listOf(a.id, b.id), runner.started)
        queue.applyUpdate(RunnerUpdate.Failed(b.id, "Provider error", chargePossible = true, draftAvailable = false))
        assertEquals(listOf(a.id, b.id, c.id), runner.started)

        // A failure in the middle keeps what already finished.
        assertEquals(ConversionState.COMPLETED, jobFor("a").state)
        assertEquals(ConversionState.FAILED, jobFor("b").state)
        assertEquals(1, dao.observeBatches().first().size)
    }

    @Test fun `bounded concurrency allows more slots when configured`() = runBlocking {
        coordinator(max = 2).submit(request("a", "b", "c"))
        assertEquals(2, runner.started.size)
    }

    @Test fun `duplicate submissions never queue the same source twice`() = runBlocking {
        queue.submit(request("a"))
        val again = queue.submit(request("a", "a", "b"))
        assertEquals(listOf("a", "a"), again.alreadyActive)
        assertEquals(listOf("b"), again.queued)
        assertEquals(1, jobs().count { it.sourceId == "a" })
    }

    @Test fun `a converted score is skipped unless rescanned`() = runBlocking {
        queue.submit(request("a"))
        queue.applyUpdate(RunnerUpdate.Completed(jobFor("a").id, "ra", 1, emptyList()))
        facts.ready += "ra"

        val skipped = queue.submit(request("a"))
        assertEquals(listOf("a"), skipped.alreadyConverted)
        assertNull(skipped.batchId)

        val rescanned = queue.submit(request("a", rescan = true))
        assertEquals(listOf("a"), rescanned.queued)
    }

    @Test fun `a result that left the library no longer counts as converted`() = runBlocking {
        queue.submit(request("a"))
        queue.applyUpdate(RunnerUpdate.Completed(jobFor("a").id, "ra", 1, emptyList()))
        assertEquals(listOf("a"), queue.submit(request("a")).queued)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `nothing is queued without cost approval`() {
        runBlocking { queue.submit(request("a", "b", approved = false)) }
    }

    @Test fun `cancelling a waiting job sends nothing and a running one goes through the runner`() = runBlocking {
        queue.submit(request("a", "b"))
        val (a, b) = listOf("a", "b").map { jobFor(it) }

        queue.cancel(b.id)
        assertEquals(ConversionState.CANCELLED, jobFor("b").state)
        assertTrue(runner.cancelled.isEmpty())

        queue.cancel(a.id)
        assertEquals(listOf(a.id), runner.cancelled)
        queue.applyUpdate(RunnerUpdate.Failed(a.id, "Conversion stopped.", chargePossible = true, draftAvailable = false, cancelled = true))
        assertEquals(ConversionState.CANCELLED, jobFor("a").state)
        // b was cancelled before it started, so nothing else runs.
        assertEquals(listOf(a.id), runner.started)
    }

    @Test fun `cancelling a batch stops the running item and drops the waiting ones`() = runBlocking {
        val batch = checkNotNull(queue.submit(request("a", "b", "c")).batchId)
        queue.cancelBatch(batch)
        assertEquals(listOf(jobFor("a").id), runner.cancelled)
        assertEquals(ConversionState.CANCELLED, jobFor("b").state)
        assertEquals(ConversionState.CANCELLED, jobFor("c").state)
    }

    @Test fun `retrying a billed failure needs approval, and a saved draft is only saved`() = runBlocking {
        queue.submit(request("a", "b"))
        val a = jobFor("a")
        queue.applyUpdate(RunnerUpdate.Failed(a.id, "Timed out", chargePossible = true, draftAvailable = false))
        val b = jobFor("b")
        queue.applyUpdate(RunnerUpdate.Failed(b.id, "Couldn't save", chargePossible = true, draftAvailable = true))
        facts.drafts += b.id

        assertEquals(RetryResult.NeedsCostApproval, queue.retry(a.id))
        val retried = queue.retry(a.id, approveNewCharge = true) as RetryResult.Queued
        val retry = checkNotNull(dao.job(retried.jobId))
        assertEquals(a.id, retry.retryOf)
        assertNull(retry.resumeJournal)
        assertEquals(a.batchId, retry.batchId)

        val saved = queue.retry(b.id) as RetryResult.Queued
        assertEquals(b.id, dao.job(saved.jobId)?.resumeJournal)
        assertEquals(RetryResult.NotRetryable, queue.retry(retry.id))
    }

    @Test fun `the reader finishes a saved draft without a new request`() = runBlocking {
        queue.submit(ConversionRequest(listOf(item("a")), connection, costApproved = true))
        val a = jobFor("a")
        queue.applyUpdate(RunnerUpdate.Failed(a.id, "Interrupted", chargePossible = true, draftAvailable = true))
        facts.drafts += a.id

        queue.convertScore(item("a", pages = 1), connection, retryJournal = a.id)
        val next = jobFor("a")
        assertEquals(a.id, next.resumeJournal)
        assertEquals(3, next.pageCount)
    }

    @Test fun `after a restart dispatched jobs are reconciled and the queue moves on`() = runBlocking {
        queue.submit(request("a", "b"))
        val a = jobFor("a")
        runner.records[a.id] = RunnerUpdate.Completed(a.id, "ra", 2, emptyList())

        coordinator().recover()
        assertEquals(ConversionState.COMPLETED, jobFor("a").state)
        assertEquals(listOf(a.id, jobFor("b").id), runner.started)
    }

    @Test fun `a job the runner lost is marked unfinished instead of blocking the queue`() = runBlocking {
        queue.submit(request("a", "b"))
        coordinator().recover()
        assertEquals(ConversionState.FAILED, jobFor("a").state)
        assertTrue(jobFor("b").dispatched)
    }

    @Test fun `a started job the runner puts back waits again and keeps its slot`() = runBlocking {
        queue.submit(request("a", "b"))
        val a = jobFor("a")
        queue.applyUpdate(RunnerUpdate.Running(a.id, null, false))
        queue.applyUpdate(RunnerUpdate.Waiting(a.id))
        assertEquals(ConversionState.QUEUED, jobFor("a").state)
        assertTrue(jobFor("a").dispatched)
        assertEquals("nothing overtakes it", listOf(a.id), runner.started)
    }

    @Test fun `updates after a job finished are ignored`() = runBlocking {
        queue.submit(request("a"))
        val a = jobFor("a")
        queue.applyUpdate(RunnerUpdate.Completed(a.id, "ra", 1, emptyList()))
        queue.applyUpdate(RunnerUpdate.Running(a.id, 10, false))
        assertEquals(ConversionState.COMPLETED, jobFor("a").state)
    }

    @Test fun `clearing finished jobs keeps active ones and empty batches go`() = runBlocking {
        queue.submit(request("a"))
        queue.applyUpdate(RunnerUpdate.Completed(jobFor("a").id, "ra", 1, emptyList()))
        queue.submit(request("b"))
        queue.clearFinished()
        assertEquals(listOf("b"), jobs().map { it.sourceId })
        assertEquals(1, dao.observeBatches().first().size)
    }

    @Test fun `history keeps only the newest finished jobs`() = runBlocking {
        val small = ConversionCoordinator(dao, runner, facts, keepHistory = 2, clock = { now++ })
        listOf("a", "b", "c").forEach { source ->
            small.submit(request(source))
            small.applyUpdate(RunnerUpdate.Completed(jobFor(source).id, "r$source", 1, emptyList()))
        }
        assertEquals(listOf("b", "c"), jobs().map { it.sourceId })
    }

    @Test fun `a runner that refuses to start fails the job and frees the slot`() = runBlocking {
        runner.refuse = true
        queue.submit(request("a", "b"))
        assertEquals(ConversionState.FAILED, jobFor("a").state)
        assertEquals(ConversionState.FAILED, jobFor("b").state)
    }

    private fun midi(source: String, content: String = "v1") =
        ConversionRequest.onDevice(ConversionKind.MIDI, source, "Score $source", content)

    private suspend fun midiJob(source: String) = jobs().last { it.sourceId == source && it.kind == ConversionKind.MIDI }

    @Test fun `an on-device conversion needs no connection or approval`() = runBlocking {
        assertEquals(listOf("a"), queue.submit(midi("a")).queued)
        val job = midiJob("a")
        assertEquals(listOf(job.id), runner.started)
        assertNull(job.connectionId)
        assertNull(dao.batch(job.batchId)?.providerLabel)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `approving a cost isn't enough without a connection to send to`() {
        runBlocking { queue.submit(ConversionRequest(listOf(item("a")), connection = null, costApproved = true)) }
    }

    @Test fun `an on-device conversion doesn't wait behind provider requests, nor hold them up`() = runBlocking {
        queue.submit(request("a", "b"))
        queue.submit(midi("a"))
        queue.submit(midi("b"))
        assertEquals("one of each kind of work at a time", listOf(jobs().first { it.sourceId == "a" }.id, midiJob("a").id), runner.started)

        queue.applyUpdate(RunnerUpdate.Completed(midiJob("a").id, "ma", 1, emptyList()))
        assertEquals(midiJob("b").id, runner.started.last())
        assertFalse(jobs().first { it.sourceId == "b" && it.kind == ConversionKind.MUSICXML }.dispatched)
    }

    @Test fun `an unchanged score isn't exported twice, an edited one is`() = runBlocking {
        queue.submit(midi("a"))
        queue.applyUpdate(RunnerUpdate.Completed(midiJob("a").id, "ma", 1, emptyList()))
        facts.ready += "ma"
        assertEquals(listOf("a"), queue.submit(midi("a")).alreadyConverted)
        assertEquals(listOf("a"), queue.submit(midi("a", "v2")).queued)
    }

    @Test fun `an on-device job lost in a restart retries without asking about a charge`() = runBlocking {
        queue.submit(midi("a"))
        coordinator().recover()
        val lost = midiJob("a")
        assertEquals(ConversionState.FAILED, lost.state)
        assertFalse(lost.chargePossible)
        assertTrue(queue.retry(lost.id) is RetryResult.Queued)
    }

    class FakeRunner : ConversionRunner {
        val started = mutableListOf<String>()
        val quiet = mutableListOf<Boolean>()
        val cancelled = mutableListOf<String>()
        val records = mutableMapOf<String, RunnerUpdate>()
        var refuse = false
        private val flow = MutableStateFlow<List<RunnerUpdate>>(emptyList())

        override suspend fun start(job: ConversionJobEntity, quiet: Boolean) {
            if (refuse) throw IllegalStateException("refused")
            started += job.id
            this.quiet += quiet
        }

        override fun cancel(jobId: String) { cancelled += jobId }
        override fun updates(): Flow<List<RunnerUpdate>> = flow
        override suspend fun lookup(jobId: String): RunnerUpdate? = records[jobId]
    }

    class FakeFacts : ConversionFacts {
        val ready = mutableSetOf<String>()
        val drafts = mutableSetOf<String>()
        override suspend fun resultReady(fileId: String) = fileId in ready
        override suspend fun draftSaved(journal: String) = journal in drafts
    }
}
