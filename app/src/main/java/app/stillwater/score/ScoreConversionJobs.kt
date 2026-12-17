package app.stillwater.score

import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.conversions.ApprovedConnection
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.conversions.ConversionState
import java.util.UUID

/** The connection as the conversion queue records it: its id and fingerprint, and a label without its URL or key. */
internal fun AiConnectionEntity.approvedForScores() = ApprovedConnection(id, scoreFingerprint(), "$name ($model)")

/** A queued conversion as the reader shows it (the reader and Downloads › Conversions read the same job). */
internal fun ConversionJobEntity.toScoreStatus(): ScoreConversionStatus? {
    val id = UUID.fromString(id)
    return when (state) {
        ConversionState.QUEUED -> ScoreConversionStatus.Queued(id)
        ConversionState.RUNNING -> ScoreConversionStatus.Running(id, progress, saving)
        ConversionState.COMPLETED -> resultFileId?.let { file ->
            ScoreConversionStatus.Complete(id, file, measures, warnings?.lines().orEmpty())
        }
        ConversionState.FAILED, ConversionState.CANCELLED -> {
            val journalId = UUID.fromString(journal)
            ScoreConversionStatus.Failed(
                id, message ?: "Stillwater could not finish the conversion.", chargePossible,
                journalId.takeIf { draftAvailable }, journalId,
            )
        }
    }
}
