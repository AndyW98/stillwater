package app.stillwater.score

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.score.ScoreConversionWorker.Companion.CHARGE
import app.stillwater.score.ScoreConversionWorker.Companion.COUNT
import app.stillwater.score.ScoreConversionWorker.Companion.CONNECTION
import app.stillwater.score.ScoreConversionWorker.Companion.DRAFT
import app.stillwater.score.ScoreConversionWorker.Companion.FILE
import app.stillwater.score.ScoreConversionWorker.Companion.FINGERPRINT
import app.stillwater.score.ScoreConversionWorker.Companion.FINISHED
import app.stillwater.score.ScoreConversionWorker.Companion.MEASURES
import app.stillwater.score.ScoreConversionWorker.Companion.MESSAGE
import app.stillwater.score.ScoreConversionWorker.Companion.PROGRESS
import app.stillwater.score.ScoreConversionWorker.Companion.RESUME
import app.stillwater.score.ScoreConversionWorker.Companion.SAVING
import app.stillwater.score.ScoreConversionWorker.Companion.SOURCE
import app.stillwater.score.ScoreConversionWorker.Companion.START
import app.stillwater.score.ScoreConversionWorker.Companion.WARNINGS
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal sealed interface ScoreConversionStatus {
    val id: UUID
    data class Queued(override val id: UUID) : ScoreConversionStatus
    data class Running(override val id: UUID, val percent: Int?, val saving: Boolean) : ScoreConversionStatus
    data class Complete(override val id: UUID, val fileId: String, val measures: Int, val warnings: List<String>) : ScoreConversionStatus
    data class Failed(
        override val id: UUID,
        val message: String,
        val chargePossible: Boolean,
        val savedDraft: UUID?,
        val journalId: UUID = id,
    ) : ScoreConversionStatus
}

internal data class CurrentScoreConversion(val status: ScoreConversionStatus?)

internal class ScoreConversionScheduler(
    private val context: Context,
    private val resultIsReady: suspend (UUID) -> Boolean = { false },
) {
    private val work get() = WorkManager.getInstance(context)

    suspend fun enqueue(sourceId: String, start: Int, count: Int, connection: AiConnectionEntity, retryOf: UUID? = null) {
        require(start >= 0 && count > 0)
        if (retryOf != null) {
            val saved = withContext(Dispatchers.IO) {
                ScoreConversionCheckpoint(ScoreConversionWorker.root(context), retryOf).hasDraft()
            }
            if (saved || resultIsReady(retryOf)) {
                saveDraft(sourceId, retryOf)
                return
            }
        }
        enqueue(sourceId, workDataOf(
            SOURCE to sourceId, START to start, COUNT to count, CONNECTION to connection.id,
            FINGERPRINT to connection.scoreFingerprint(),
        ))
    }

    /** An approved retry of library import uses the original journal and never calls the provider. */
    suspend fun saveDraft(sourceId: String, journalId: UUID) {
        enqueue(sourceId, workDataOf(SOURCE to sourceId, RESUME to journalId.toString()), journalId)
    }

    private suspend fun enqueue(sourceId: String, input: androidx.work.Data, journalId: UUID? = null) {
        // Vision endpoints can live on a local Wi-Fi network without Android-validated Internet access.
        val builder = OneTimeWorkRequestBuilder<ScoreConversionWorker>()
            .setInputData(input)
            .addTag("$ORDER${System.currentTimeMillis()}")
            .keepResultsForAtLeast(365, TimeUnit.DAYS)
        if (journalId != null) builder.addTag("$JOURNAL$journalId")
        work.enqueueUniqueWork(name(sourceId), ExistingWorkPolicy.KEEP, builder.build()).await()
    }

    fun status(sourceId: String): Flow<CurrentScoreConversion> =
        work.getWorkInfosForUniqueWorkFlow(name(sourceId)).map { infos ->
            withContext(Dispatchers.IO) {
                CurrentScoreConversion(statusOf(infos) { ScoreConversionCheckpoint(ScoreConversionWorker.root(context), it) })
            }
        }.distinctUntilChanged()

    fun cancel(id: UUID) { work.cancelWorkById(id) }

    companion object {
        private const val ORDER = "score-started-"
        private const val JOURNAL = "score-journal-"
        internal fun name(sourceId: String) = "score-conversion:$sourceId"

        internal fun statusOf(
            infos: List<WorkInfo>,
            checkpoint: (UUID) -> ScoreConversionCheckpoint,
        ): ScoreConversionStatus? {
            val current = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                ?: infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
                ?: infos.maxByOrNull { info ->
                    info.tags.firstNotNullOfOrNull { tag ->
                        tag.takeIf { it.startsWith(ORDER) }?.removePrefix(ORDER)?.toLongOrNull()
                    } ?: info.outputData.getLong(FINISHED, 0L)
                }
                ?: return null
            val journalId = current.tags.firstOrNull { it.startsWith(JOURNAL) }
                ?.removePrefix(JOURNAL)?.let(UUID::fromString) ?: current.id
            val result = current.outputData
            return when (current.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ScoreConversionStatus.Queued(current.id)
                WorkInfo.State.RUNNING -> ScoreConversionStatus.Running(
                    current.id, current.progress.getInt(PROGRESS, -1).takeIf { it >= 0 },
                    current.progress.getBoolean(SAVING, false),
                )
                WorkInfo.State.SUCCEEDED -> result.getString(FILE)?.let { id -> ScoreConversionStatus.Complete(
                    current.id, id, result.getInt(MEASURES, 0), result.getStringArray(WARNINGS).orEmpty().toList(),
                ) }
                WorkInfo.State.FAILED -> ScoreConversionStatus.Failed(
                    current.id, result.getString(MESSAGE) ?: "Stillwater could not finish the conversion.",
                    result.getBoolean(CHARGE, false), journalId.takeIf { result.getBoolean(DRAFT, false) }, journalId,
                )
                WorkInfo.State.CANCELLED -> checkpoint(journalId).let { saved ->
                    ScoreConversionStatus.Failed(
                        current.id, "Conversion stopped.", saved.submitted(), journalId.takeIf { saved.hasDraft() }, journalId,
                    )
                }
            }
        }
    }
}
