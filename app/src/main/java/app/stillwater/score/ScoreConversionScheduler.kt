package app.stillwater.score

import androidx.work.WorkInfo
import app.stillwater.score.ScoreConversionWorker.Companion.CHARGE
import app.stillwater.score.ScoreConversionWorker.Companion.DRAFT
import app.stillwater.score.ScoreConversionWorker.Companion.FILE
import app.stillwater.score.ScoreConversionWorker.Companion.FINISHED
import app.stillwater.score.ScoreConversionWorker.Companion.MEASURES
import app.stillwater.score.ScoreConversionWorker.Companion.MESSAGE
import app.stillwater.score.ScoreConversionWorker.Companion.PROGRESS
import app.stillwater.score.ScoreConversionWorker.Companion.SAVING
import app.stillwater.score.ScoreConversionWorker.Companion.WARNINGS
import java.util.UUID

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

/**
 * Reads a score conversion's WorkManager record. Jobs are submitted through
 * [app.stillwater.conversions.ConversionCoordinator]; this only interprets what the worker reported.
 */
internal object ScoreConversionScheduler {
    internal const val ORDER = "score-started-"
    internal const val JOURNAL = "score-journal-"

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
