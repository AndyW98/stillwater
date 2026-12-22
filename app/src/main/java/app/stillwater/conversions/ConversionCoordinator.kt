package app.stillwater.conversions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** One file to convert. Pages are 0-based; the whole document is `startPage = 0, pageCount = pages`. */
data class ConversionItem(val sourceId: String, val title: String, val startPage: Int, val pageCount: Int)

/** The connection the person approved, identified without its URL or key. */
data class ApprovedConnection(val id: String, val fingerprint: String, val label: String)

/**
 * The shared request every launch surface submits (#122): the reader's single score, a library multi-select,
 * Convert all PDFs and rescans of outdated scores (#121) all build one of these.
 */
data class ConversionRequest(
    val items: List<ConversionItem>,
    /** The approved provider; null for a kind that runs on this device. */
    val connection: ApprovedConnection?,
    /** The person saw that the provider may charge and confirmed. Required for every kind that [ConversionKind.usesProvider]. */
    val costApproved: Boolean,
    val kind: ConversionKind = ConversionKind.MUSICXML,
    val origin: String = ORIGIN_READER,
    val label: String? = null,
    /** Convert again even when a finished result with the same key is still in the library. */
    val rescan: Boolean = false,
    /** For a kind that runs on this device: what the result is made from, so unchanged content isn't converted twice. */
    val contentKey: String? = null,
) {
    companion object {
        /** A free conversion of one file on this device. */
        fun onDevice(kind: ConversionKind, sourceId: String, title: String, contentKey: String): ConversionRequest {
            require(!kind.usesProvider)
            return ConversionRequest(
                listOf(ConversionItem(sourceId, title, 0, 1)), connection = null, costApproved = false, kind = kind, contentKey = contentKey,
            )
        }

        const val ORIGIN_READER = "reader"
        const val ORIGIN_SELECTION = "selection"
        const val ORIGIN_CONVERT_ALL = "convert-all"
        const val ORIGIN_RESCAN = "rescan"
    }
}

/** What happened to each submitted item. Nothing is ever queued twice for the same source. */
data class ConversionSubmission(
    val batchId: String?,
    val queued: List<String>,
    /** Source ids that already have a queued or running conversion of this kind. */
    val alreadyActive: List<String>,
    /** Source ids whose identical earlier conversion is still in the library. */
    val alreadyConverted: List<String>,
)

sealed interface RetryResult {
    data class Queued(val jobId: String) : RetryResult
    /** Pages were sent before and no draft was saved: starting again may charge again, so ask first. */
    data object NeedsCostApproval : RetryResult
    /** Only failed or cancelled jobs can be retried. */
    data object NotRetryable : RetryResult
}

/** What the background runner reports for a job it was given. */
sealed interface RunnerUpdate {
    val jobId: String
    data class Waiting(override val jobId: String) : RunnerUpdate
    data class Running(override val jobId: String, val percent: Int?, val saving: Boolean) : RunnerUpdate
    data class Completed(override val jobId: String, val fileId: String, val measures: Int, val warnings: List<String>) : RunnerUpdate
    data class Failed(
        override val jobId: String, val message: String, val chargePossible: Boolean, val draftAvailable: Boolean,
        val cancelled: Boolean = false,
    ) : RunnerUpdate
}

/** Runs dispatched jobs in the background (WorkManager on Android, a fake in tests). */
interface ConversionRunner {
    suspend fun start(job: ConversionJobEntity, quiet: Boolean)
    fun cancel(jobId: String)
    /** Updates for every job the runner knows, re-emitted whenever any changes. */
    fun updates(): Flow<List<RunnerUpdate>>
    /** The runner's last word on a job, or null if it has no record of it (pruned, or never started). */
    suspend fun lookup(jobId: String): RunnerUpdate?
}

/** What the coordinator needs to know about the device's files and drafts. */
interface ConversionFacts {
    /** The library file exists and finished importing. */
    suspend fun resultReady(fileId: String): Boolean
    /** A finished draft for [journal] is saved and can be added without another request. */
    suspend fun draftSaved(journal: String): Boolean
}

/**
 * The one conversion coordinator (#122). Every entry point submits here; Downloads › Conversions and the reader
 * observe the same persisted jobs. It owns deduplication, bounded concurrency, cancellation, retries and recovery,
 * and hands each job to a [ConversionRunner] when a slot is free.
 */
class ConversionCoordinator(
    private val dao: ConversionJobDao,
    private val runner: ConversionRunner,
    private val facts: ConversionFacts,
    /** Heavy conversions run one at a time by default (#121: bounded memory on phones); on-device kinds have their own slots. */
    private val maxConcurrent: Int = 1,
    private val keepHistory: Int = 200,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val lock = Mutex()

    fun jobs(): Flow<List<ConversionJobEntity>> = dao.observeJobs()
    fun batches(): Flow<List<ConversionBatchEntity>> = dao.observeBatches()
    fun latest(sourceId: String, kind: ConversionKind = ConversionKind.MUSICXML): Flow<ConversionJobEntity?> =
        dao.observeLatest(sourceId, kind)

    /** Recovers jobs the last run left with the runner, then follows the runner's updates. Call once at start-up. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            // A failure here must not take the app down; the jobs stay as they are and the next start tries again.
            guarded { recover() }
            // WorkManager re-sends every record whenever one changes: apply only what changed since the last look.
            val seen = HashMap<String, RunnerUpdate>()
            runner.updates().collect { updates ->
                updates.forEach { update ->
                    if (seen.put(update.jobId, update) != update) guarded { applyUpdate(update) }
                }
            }
        }
    }

    suspend fun submit(request: ConversionRequest): ConversionSubmission {
        require(!request.kind.usesProvider || (request.costApproved && request.connection != null)) {
            "Conversions that send pages to a provider need the person's approval first."
        }
        require(request.items.isNotEmpty())
        val submission = lock.withLock {
            val now = clock()
            val batchId = newId()
            val queued = mutableListOf<ConversionJobEntity>()
            val active = mutableListOf<String>()
            val converted = mutableListOf<String>()
            val seen = mutableSetOf<String>()
            request.items.forEach { item ->
                require(item.startPage >= 0 && item.pageCount > 0)
                if (!seen.add(item.sourceId) || dao.active(item.sourceId, request.kind) != null) {
                    active += item.sourceId
                    return@forEach
                }
                val key = requestKey(request.kind, item, request.connection?.fingerprint ?: request.contentKey.orEmpty())
                val done = if (request.rescan) null else dao.completed(key)
                if (done?.resultFileId != null && facts.resultReady(done.resultFileId)) {
                    converted += item.sourceId
                    return@forEach
                }
                queued += ConversionJobEntity(
                    id = newId(), batchId = batchId, kind = request.kind, sourceId = item.sourceId, sourceTitle = item.title,
                    position = queued.size, requestKey = key, connectionId = request.connection?.id,
                    connectionFingerprint = request.connection?.fingerprint, startPage = item.startPage,
                    pageCount = item.pageCount, createdAt = now,
                )
            }
            if (queued.isNotEmpty()) {
                dao.insert(ConversionBatchEntity(
                    batchId, request.label ?: defaultLabel(request.kind, queued), request.kind, request.origin,
                    request.connection?.label, request.costApproved, now,
                ), queued)
            }
            ConversionSubmission(batchId.takeIf { queued.isNotEmpty() }, queued.map { it.sourceId }, active, converted)
        }
        dispatch()
        return submission
    }

    /**
     * Retries a failed or cancelled job as a new job in the same batch. A saved draft (or a result that reached the
     * library) is only saved again, never re-sent. Re-sending pages that may already have been billed needs
     * [approveNewCharge].
     */
    suspend fun retry(jobId: String, approveNewCharge: Boolean = false): RetryResult {
        val result = lock.withLock {
            val old = dao.job(jobId) ?: return RetryResult.NotRetryable
            if (old.state != ConversionState.FAILED && old.state != ConversionState.CANCELLED) return RetryResult.NotRetryable
            if (dao.active(old.sourceId, old.kind) != null) return RetryResult.NotRetryable
            val saveOnly = facts.draftSaved(old.journal) || facts.resultReady(old.journal)
            if (!saveOnly && old.chargePossible && !approveNewCharge) return RetryResult.NeedsCostApproval
            val job = old.copy(
                id = newId(), retryOf = old.id, resumeJournal = if (saveOnly) old.journal else null,
                state = ConversionState.QUEUED, dispatched = false, progress = null, saving = false, message = null,
                chargePossible = false, draftAvailable = false, resultFileId = null, measures = 0, warnings = null,
                createdAt = clock(), updatedAt = clock(), finishedAt = null,
            )
            dao.insertJobs(listOf(job))
            RetryResult.Queued(job.id)
        }
        dispatch()
        return result
    }

    /**
     * Retries every failed or cancelled score of a batch, leaving out attempts an earlier retry replaced. Without
     * [approveNewCharge], scores whose pages may already have been billed are left as they are. Returns how many were queued.
     */
    suspend fun retryBatch(batchId: String, approveNewCharge: Boolean = false): Int {
        val jobs = dao.jobsIn(batchId)
        val replaced = jobs.mapNotNull { it.retryOf }.toSet()
        return jobs.filter { it.id !in replaced && (it.state == ConversionState.FAILED || it.state == ConversionState.CANCELLED) }
            .sortedBy { it.position }
            .count { retry(it.id, approveNewCharge) is RetryResult.Queued }
    }

    /** Finishes saving [journal]'s draft (from the reader's "Finish saving"). Never calls the provider. */
    suspend fun saveDraft(sourceId: String, journal: String): RetryResult {
        val old = dao.finishedWithJournal(sourceId, journal) ?: return RetryResult.NotRetryable
        if (!facts.draftSaved(journal) && !facts.resultReady(journal)) return RetryResult.NotRetryable
        return retry(old.id)
    }

    /**
     * The reader's single-score conversion. When [retryJournal] names an earlier attempt whose draft is saved, that
     * draft is saved instead and nothing is sent; otherwise the selected pages are submitted as a new request.
     */
    suspend fun convertScore(item: ConversionItem, connection: ApprovedConnection, retryJournal: String?) {
        if (retryJournal != null && saveDraft(item.sourceId, retryJournal) is RetryResult.Queued) return
        // Asking again from the score is an explicit request for a new draft, so it isn't skipped as converted.
        submit(ConversionRequest(
            listOf(item), connection, costApproved = true, origin = ConversionRequest.ORIGIN_READER, rescan = true,
        ))
    }

    /** Stops a job. A queued job that never reached the runner is cancelled at once and sends nothing. */
    suspend fun cancel(jobId: String) {
        val job = lock.withLock {
            val job = dao.job(jobId) ?: return
            if (job.state.finished) return
            if (!job.dispatched) {
                dao.update(job.copy(
                    state = ConversionState.CANCELLED, message = "Cancelled before it started.",
                    updatedAt = clock(), finishedAt = clock(),
                ))
                return
            }
            job
        }
        runner.cancel(job.id)
    }

    suspend fun cancelBatch(batchId: String) {
        dao.jobsIn(batchId).filter { !it.state.finished }.forEach { cancel(it.id) }
    }

    /** Clears finished jobs from the list. Converted files and the originals stay in the library. */
    suspend fun clearFinished() = lock.withLock { dao.clearFinished() }

    /** Applies the runner's report, then frees the slot for the next waiting job. */
    suspend fun applyUpdate(update: RunnerUpdate) {
        val finishedNow = lock.withLock {
            val job = dao.job(update.jobId) ?: return
            if (job.state.finished) return
            val next = merge(job, update)
            if (next != job) dao.update(next.copy(updatedAt = clock()))
            next.state.finished
        }
        if (finishedNow) {
            dao.prune(keepHistory)
            dispatch()
        }
    }

    /** After a restart: reconcile jobs the runner was given, then fill free slots. */
    suspend fun recover() {
        dao.dispatchedUnfinished().forEach { job ->
            val update = runner.lookup(job.id) ?: RunnerUpdate.Failed(
                job.id, "Stillwater stopped before this conversion finished.",
                // Pages may have been sent before the stop, so a retry asks before possibly paying again.
                chargePossible = job.kind.usesProvider, draftAvailable = facts.draftSaved(job.journal),
            )
            applyUpdate(update)
        }
        dispatch()
    }

    /**
     * Starts waiting jobs, oldest first, while fewer than [maxConcurrent] are with the runner. Work on this device
     * takes moments and has its own slots, so it never waits behind a long provider conversion.
     */
    suspend fun dispatch() {
        val starting = lock.withLock {
            val running = dao.dispatchedUnfinished()
            dao.waiting().groupBy { it.kind.usesProvider }.flatMap { (provider, jobs) ->
                jobs.take((maxConcurrent - running.count { it.kind.usesProvider == provider }).coerceAtLeast(0))
            }.map { job ->
                job.copy(dispatched = true, updatedAt = clock()).also { dao.update(it) }
            }
        }
        starting.forEach { job ->
            // Items of a multi-score batch finish without a notification each; a single score still notifies.
            val quiet = dao.jobsIn(job.batchId).map { it.sourceId }.distinct().size > 1
            try {
                runner.start(job, quiet)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                applyUpdate(RunnerUpdate.Failed(job.id, "Android could not start this conversion.", false, false))
            }
        }
    }

    private fun merge(job: ConversionJobEntity, update: RunnerUpdate): ConversionJobEntity = when (update) {
        // Also a started job the runner put back, for example until the phone is online again.
        is RunnerUpdate.Waiting -> job.copy(state = ConversionState.QUEUED, progress = null, saving = false)
        is RunnerUpdate.Running -> job.copy(
            state = ConversionState.RUNNING, progress = update.percent ?: job.progress, saving = update.saving,
        )
        is RunnerUpdate.Completed -> job.copy(
            state = ConversionState.COMPLETED, progress = 100, saving = false, resultFileId = update.fileId,
            measures = update.measures, warnings = update.warnings.joinToString("\n").ifEmpty { null },
            message = null, finishedAt = clock(),
        )
        is RunnerUpdate.Failed -> job.copy(
            state = if (update.cancelled) ConversionState.CANCELLED else ConversionState.FAILED, saving = false,
            message = update.message, chargePossible = update.chargePossible, draftAvailable = update.draftAvailable,
            finishedAt = clock(),
        )
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Conversions", "Couldn't update the conversion queue", e)
        }
    }

    companion object {
        fun requestKey(kind: ConversionKind, item: ConversionItem, fingerprint: String): String =
            listOf(kind.name, item.sourceId, item.startPage, item.pageCount, fingerprint).joinToString("|")

        private fun defaultLabel(kind: ConversionKind, jobs: List<ConversionJobEntity>): String =
            if (jobs.size == 1) jobs.single().sourceTitle else "${jobs.size} scores to ${kind.label}"
    }
}
