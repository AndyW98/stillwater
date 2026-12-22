package app.stillwater.conversions

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import app.stillwater.midi.MidiExportWorker
import app.stillwater.score.ScoreConversionCheckpoint
import app.stillwater.score.ScoreConversionScheduler
import app.stillwater.score.ScoreConversionStatus
import app.stillwater.score.ScoreConversionWorker
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Runs coordinator jobs as [ScoreConversionWorker]s, or [MidiExportWorker]s for MIDI (#97). The WorkManager request id is the job id, so the worker's
 * checkpoint journal and saved result id match the job, and a job is never enqueued twice.
 */
internal class WorkManagerConversionRunner(
    private val context: Context,
    private val checkpointRoot: () -> File = { ScoreConversionWorker.root(context) },
) : ConversionRunner {
    private val work get() = WorkManager.getInstance(context)

    override suspend fun start(job: ConversionJobEntity, quiet: Boolean) {
        val (worker, input) = when (job.kind) {
            ConversionKind.MUSICXML -> ScoreConversionWorker::class.java to scoreInput(job, quiet)
            ConversionKind.MIDI -> MidiExportWorker::class.java to MidiExportWorker.input(job, quiet)
        }
        // Vision endpoints can live on a local Wi-Fi network without Android-validated Internet access: no constraints.
        val request = OneTimeWorkRequest.Builder(worker)
            .setId(UUID.fromString(job.id))
            .setInputData(input)
            .addTag(TAG)
            .addTag("${ScoreConversionScheduler.ORDER}${job.createdAt}")
            .addTag("${ScoreConversionScheduler.JOURNAL}${job.journal}")
            .keepResultsForAtLeast(30, TimeUnit.DAYS)
            // For a batch item the worker puts back before sending anything (offline, or refused by Android).
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        work.enqueueUniqueWork(name(job.id), ExistingWorkPolicy.KEEP, request).await()
    }

    private fun scoreInput(job: ConversionJobEntity, quiet: Boolean): Data =
        if (job.resumeJournal != null) {
            workDataOf(
                ScoreConversionWorker.SOURCE to job.sourceId, ScoreConversionWorker.RESUME to job.resumeJournal,
                ScoreConversionWorker.QUIET to quiet,
            )
        } else {
            workDataOf(
                ScoreConversionWorker.SOURCE to job.sourceId, ScoreConversionWorker.START to job.startPage,
                ScoreConversionWorker.COUNT to job.pageCount, ScoreConversionWorker.CONNECTION to job.connectionId,
                ScoreConversionWorker.FINGERPRINT to job.connectionFingerprint, ScoreConversionWorker.QUIET to quiet,
            )
        }

    override fun cancel(jobId: String) {
        work.cancelWorkById(UUID.fromString(jobId))
    }

    override fun updates(): Flow<List<RunnerUpdate>> = work.getWorkInfosByTagFlow(TAG)
        .map { infos -> withContext(Dispatchers.IO) { infos.map(::toUpdate) } }
        .distinctUntilChanged()

    override suspend fun lookup(jobId: String): RunnerUpdate? {
        val info = work.getWorkInfoByIdFlow(UUID.fromString(jobId)).first() ?: return null
        return withContext(Dispatchers.IO) { toUpdate(info) }
    }

    private fun toUpdate(info: WorkInfo): RunnerUpdate = updateOf(info) { ScoreConversionCheckpoint(checkpointRoot(), it) }

    companion object {
        const val TAG = "conversion-job"
        internal fun name(jobId: String) = "conversion-job:$jobId"

        /** Translates one worker record into the coordinator's terms. */
        internal fun updateOf(info: WorkInfo, checkpoint: (UUID) -> ScoreConversionCheckpoint): RunnerUpdate {
            val jobId = info.id.toString()
            return when (val status = ScoreConversionScheduler.statusOf(listOf(info), checkpoint)) {
                is ScoreConversionStatus.Queued -> RunnerUpdate.Waiting(jobId)
                is ScoreConversionStatus.Running -> RunnerUpdate.Running(jobId, status.percent, status.saving)
                is ScoreConversionStatus.Complete -> RunnerUpdate.Completed(jobId, status.fileId, status.measures, status.warnings)
                is ScoreConversionStatus.Failed -> RunnerUpdate.Failed(
                    jobId, status.message, status.chargePossible, status.savedDraft != null,
                    cancelled = info.state == WorkInfo.State.CANCELLED,
                )
                null -> RunnerUpdate.Failed(jobId, "Stillwater could not finish the conversion.", false, false)
            }
        }
    }
}
