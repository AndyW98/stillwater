package app.stillwater.score

import kotlinx.serialization.Serializable

/**
 * How a converted score was made (#120). [pipelineVersion] decides whether it is out of date; the app version and
 * model are only shown. Recorded when the pages are read, so a draft saved later keeps the version that read it.
 */
@Serializable
data class ScoreProvenance(
    val pipelineVersion: Int,
    val appVersion: String?,
    /** The AI model that read the pages. Never the connection's URL or key. */
    val model: String?,
    /** The source pages that were read, 0-based. */
    val startPage: Int,
    val pageCount: Int,
    val convertedAt: Long,
)

enum class ProcessingStatus {
    /** Made by this version of the conversion (or a newer one, after restoring a newer backup). */
    CURRENT,
    /** Older, but converting again wouldn't add anything worth having. */
    COMPATIBLE,
    /** Out of date: converting again may add something newer features use. */
    RECOMMENDED,
    /** Converted before versions were recorded. Not the same as out of date. */
    UNKNOWN,
}

/** One converted score, as Music details and the "outdated only" filter (#121) see it. */
data class ScoreProcessing(
    val musicXmlId: String,
    /** The original it was converted from; null when that is no longer in the library. */
    val sourceId: String?,
    val provenance: ScoreProvenance?,
    val status: ProcessingStatus = ScorePipeline.status(provenance),
)

/**
 * The version of the sheet music → MusicXML conversion, separate from the app's version (#120).
 *
 * Add a [Change] when conversion starts producing something different (prompts, staff finding, the score map).
 * Set `recommended` only when scores made before it lack something a feature needs: those scores are then shown as
 * out of date, and converting them again can cost the person money.
 */
object ScorePipeline {
    /** [adds] completes "Converting again may add: …". */
    data class Change(val version: Int, val adds: String, val recommended: Boolean)

    /** Everything since version 1, the first that was recorded, oldest first. */
    val CHANGES: List<Change> = emptyList()

    val VERSION: Int = version(CHANGES)

    internal fun version(changes: List<Change>): Int = changes.maxOfOrNull { it.version } ?: 1

    fun status(made: ScoreProvenance?, changes: List<Change> = CHANGES): ProcessingStatus = when {
        made == null -> ProcessingStatus.UNKNOWN
        made.pipelineVersion >= version(changes) -> ProcessingStatus.CURRENT
        reasons(made, changes).isNotEmpty() -> ProcessingStatus.RECOMMENDED
        else -> ProcessingStatus.COMPATIBLE
    }

    /** What converting [made] again may add. */
    fun reasons(made: ScoreProvenance?, changes: List<Change> = CHANGES): List<String> =
        if (made == null) emptyList() else changes.filter { it.recommended && it.version > made.pipelineVersion }.map { it.adds }
}
