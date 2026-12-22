package app.stillwater.conversions

import app.stillwater.core.model.ContentRole
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.IngestRequest
import app.stillwater.score.PlayAlongSources
import app.stillwater.score.ProcessingStatus
import app.stillwater.score.ScoreProcessing
import app.stillwater.score.ScoreProvenance
import app.stillwater.testing.TestLibrary
import app.stillwater.versions.FileLinkEntity
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config

/** Bulk conversion (#121): a real library and the real queue, with a fake runner standing in for WorkManager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BulkConversionsTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var lib: TestLibrary
    private val runner = ConversionCoordinatorTest.FakeRunner()
    private val facts = ConversionCoordinatorTest.FakeFacts()
    private lateinit var queue: ConversionCoordinator
    private lateinit var bulk: BulkConversions
    private var now = 1_000L

    private val connection = ApprovedConnection("vision", "fingerprint", "Vision (model)")

    @Before fun setUp() {
        lib = TestLibrary(folder.root)
        restart()
    }

    @After fun tearDown() = lib.close()

    /** New objects over the same database, as after the app's process was stopped. */
    private fun restart() {
        queue = ConversionCoordinator(lib.db.conversions(), runner, facts, clock = { now++ })
        bulk = BulkConversions(lib.library, lib.db.versions(), lib.db.conversions(), queue)
    }

    private suspend fun pdf(title: String, role: ContentRole? = ContentRole.SHEET_MUSIC): String {
        val id = lib.add(IngestRequest.File("content://docs/$title.pdf", keepInPlace = false, title = title, expectedKind = FileKind.PDF))
        lib.library.setRole(listOf(id), role)
        return id
    }

    /** The finished MusicXML the worker would have added for [source]. */
    private suspend fun musicXmlFor(source: String): String {
        val id = lib.add(IngestRequest.File("content://docs/draft.musicxml", keepInPlace = false, title = "Draft", expectedKind = FileKind.OTHER))
        lib.db.versions().link(FileLinkEntity(id, source, PlayAlongSources.RELATION))
        facts.ready += id
        return id
    }

    private suspend fun jobs() = lib.db.conversions().observeJobs().first()
    private suspend fun jobFor(source: String) = jobs().last { it.sourceId == source }
    private suspend fun finish(source: String) = queue.applyUpdate(RunnerUpdate.Completed(jobFor(source).id, musicXmlFor(source), 8, emptyList()))
    private suspend fun fail(source: String, charge: Boolean = false, draft: Boolean = false) {
        queue.applyUpdate(RunnerUpdate.Failed(jobFor(source).id, "Failed", chargePossible = charge, draftAvailable = draft))
        if (draft) facts.drafts += jobFor(source).journal
    }

    @Test fun `a selection keeps its order and says why files are left out`() = runBlocking {
        val b = pdf("Bach")
        val a = pdf("Albeniz", role = null)
        val book = pdf("Theory book", ContentRole.BOOK)
        val video = lib.add(IngestRequest.File("content://docs/clip.mp4", keepInPlace = false, title = "Clip"))
        val gone = pdf("Gone")
        checkNotNull(lib.library.mediaFileOrUri(checkNotNull(lib.library.get(gone))).first).delete()

        val plan = bulk.plan(listOf(b, a, book, video, gone))
        assertEquals(listOf(b, a), plan.scores.map { it.id })
        assertEquals(listOf(true, false), plan.scores.map { it.markedAsMusic })
        assertEquals(listOf(12, 12), plan.scores.map { it.pages })
        assertEquals(
            listOf(BulkSkipReason.NOT_MUSIC, BulkSkipReason.NOT_A_PDF, BulkSkipReason.MISSING), plan.skipped.map { it.reason },
        )
    }

    @Test fun `a PDF that is still arriving or whose pages are unknown is left out`() = runBlocking {
        val arriving = pdf("Arriving")
        lib.db.localFiles().setStatus(arriving, IngestStatus.PENDING, null)
        lib.pdfPageCount = 0
        val unknown = pdf("Unknown")
        assertEquals(listOf(BulkSkipReason.NOT_READY, BulkSkipReason.UNKNOWN_PAGES), bulk.plan(listOf(arriving, unknown)).skipped.map { it.reason })
    }

    @Test fun `convert all covers every PDF by title and nothing else`() = runBlocking {
        val b = pdf("bach")
        val a = pdf("Albeniz")
        lib.add(IngestRequest.File("content://docs/clip.mp4", keepInPlace = false, title = "Clip"))
        val plan = bulk.plan(null)
        assertEquals(listOf(a, b), plan.scores.map { it.id })
        assertTrue(plan.skipped.isEmpty())
    }

    @Test fun `converted scores are recognised, also when only some pages were read`() = runBlocking {
        val whole = pdf("Whole")
        val partial = pdf("Partial")
        val imported = pdf("History cleared")
        bulk.start(bulk.plan(listOf(whole)).scores, connection, convertAll = false)
        finish(whole)
        queue.submit(ConversionRequest(listOf(ConversionItem(partial, "Partial", 2, 1)), connection, costApproved = true))
        finish(partial)
        musicXmlFor(imported)

        assertEquals(
            listOf(ConvertedState.ALL_PAGES, ConvertedState.SOME_PAGES, ConvertedState.ALL_PAGES),
            bulk.plan(listOf(whole, partial, imported)).scores.map { it.converted },
        )
    }

    @Test fun `only scores recommended for converting again are outdated`() = runBlocking {
        val statuses = listOf(ProcessingStatus.RECOMMENDED, ProcessingStatus.COMPATIBLE, ProcessingStatus.CURRENT, ProcessingStatus.UNKNOWN)
        val ids = statuses.map { pdf(it.name) }
        val drafts = ids.map { musicXmlFor(it) }
        val unconverted = pdf("New")
        val marked = BulkConversions(lib.library, lib.db.versions(), lib.db.conversions(), queue) {
            ids.indices.associate { i -> ids[i] to ScoreProcessing(drafts[i], ids[i], null, statuses[i]) }
        }
        val scores = marked.plan(ids + unconverted).scores
        assertEquals(listOf(ids[0]), scores.filter { it.outdated }.map { it.id })
        assertEquals(BulkStarted(1, 0, 0), marked.start(scores.filter { it.outdated }, connection, convertAll = true))
        assertEquals(ConversionRequest.ORIGIN_RESCAN, lib.db.conversions().observeBatches().first().single().origin)
    }

    @Test fun `the pages recorded with a draft count after its job was cleared`() = runBlocking {
        val a = pdf("A")
        val draft = musicXmlFor(a)
        val recorded = BulkConversions(lib.library, lib.db.versions(), lib.db.conversions(), queue) {
            mapOf(a to ScoreProcessing(draft, a, ScoreProvenance(1, null, null, startPage = 0, pageCount = 1, convertedAt = 1)))
        }
        assertEquals(ConvertedState.SOME_PAGES, recorded.plan(listOf(a)).scores.single().converted)
    }

    @Test fun `a batch survives a failure, a restart and a cancel, and retries only what didn't finish`() = runBlocking {
        val ids = listOf(pdf("A"), pdf("B"), pdf("C"), pdf("D"))
        val (a, b, c, d) = ids
        assertEquals(BulkStarted(4, 0, 0), bulk.start(bulk.plan(ids).scores, connection, convertAll = false))
        val batch = lib.db.conversions().observeBatches().first().single()
        assertEquals("4 scores to MusicXML", batch.label)
        assertEquals(ConversionRequest.ORIGIN_SELECTION, batch.origin)
        assertTrue(batch.costApproved)
        assertEquals("one at a time", 1, runner.started.size)

        finish(a)
        fail(b, charge = true)
        // C is running when the process stops; WorkManager still has it.
        runner.records[jobFor(c).id] = RunnerUpdate.Running(jobFor(c).id, 20, false)
        restart()
        queue.recover()
        assertEquals(ConversionState.RUNNING, jobFor(c).state)

        queue.cancelBatch(batch.id)
        queue.applyUpdate(RunnerUpdate.Failed(jobFor(c).id, "Stopped", chargePossible = true, draftAvailable = false, cancelled = true))
        assertEquals(listOf(ConversionState.COMPLETED, ConversionState.FAILED, ConversionState.CANCELLED, ConversionState.CANCELLED), ids.map { jobFor(it).state })

        // Without approval only D, which was never sent, starts again.
        assertEquals(1, queue.retryBatch(batch.id))
        assertEquals(d, jobs().single { it.id == runner.started.last() }.sourceId)
        assertEquals(2, queue.retryBatch(batch.id, approveNewCharge = true))
        assertEquals("replaced attempts aren't retried twice", 0, queue.retryBatch(batch.id, approveNewCharge = true))
        assertEquals("the converted score is left alone", 1, jobs().count { it.sourceId == a })
        assertEquals(1, lib.db.conversions().observeBatches().first().size)
    }

    @Test fun `scores being converted can't be submitted twice`() = runBlocking {
        val a = pdf("A")
        val b = pdf("B")
        val reviewed = bulk.plan(listOf(a, b)).scores
        // Queued from the reader while the review was open.
        queue.submit(ConversionRequest(listOf(ConversionItem(a, "A", 0, 1)), connection, costApproved = true))
        assertEquals(BulkStarted(1, 0, 1), bulk.start(reviewed, connection, convertAll = true))
        assertEquals(1, jobs().count { it.sourceId == a })
        assertEquals(listOf(BulkSkipReason.ALREADY_QUEUED, BulkSkipReason.ALREADY_QUEUED), bulk.plan(listOf(a, b)).skipped.map { it.reason })
    }

    @Test fun `a score converted while the review was open isn't sent again`() = runBlocking {
        val a = pdf("A")
        val reviewed = bulk.plan(listOf(a)).scores
        musicXmlFor(a)
        assertEquals(BulkStarted(0, 0, 1), bulk.start(reviewed, connection, convertAll = false))
        assertTrue(jobs().isEmpty())
        // Ticked again on purpose, it is.
        assertEquals(1, bulk.start(bulk.plan(listOf(a)).scores, connection, convertAll = false).queued)
    }

    @Test fun `a finished draft of the whole score is saved without sending it again`() = runBlocking {
        val a = pdf("A")
        val b = pdf("B")
        bulk.start(bulk.plan(listOf(a, b)).scores, connection, convertAll = false)
        fail(a, charge = true, draft = true)
        fail(b, charge = true)

        val scores = bulk.plan(listOf(a, b)).scores
        val journal = jobFor(a).journal
        assertEquals(journal, scores[0].savedDraft)
        assertNull(scores[1].savedDraft)
        assertTrue(scores[1].sentBefore)

        assertEquals(BulkStarted(1, 1, 0), bulk.start(scores, connection, convertAll = false))
        assertEquals(journal, jobFor(a).resumeJournal)
        assertNull(jobFor(b).resumeJournal)
    }

    @Test fun `a draft that disappeared is never replaced by a paid conversion`() = runBlocking {
        val a = pdf("A")
        bulk.start(bulk.plan(listOf(a)).scores, connection, convertAll = false)
        fail(a, charge = true, draft = true)
        val scores = bulk.plan(listOf(a)).scores
        facts.drafts.clear()
        assertEquals(BulkStarted(0, 0, 1), bulk.start(scores, connection, convertAll = false))
        assertEquals(1, jobs().size)
        assertFalse(jobFor(a).state == ConversionState.QUEUED)
    }
}
