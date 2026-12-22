package app.stillwater.conversions

import app.stillwater.core.model.ContentRole
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalFile
import app.stillwater.data.local.LocalLibrary
import app.stillwater.score.PlayAlongSources
import app.stillwater.score.ProcessingStatus
import app.stillwater.score.ScoreProcessing
import app.stillwater.versions.VersionDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** How much of a PDF already has MusicXML in the library. */
enum class ConvertedState { NONE, SOME_PAGES, ALL_PAGES }

/** A PDF that can be converted, with what the person should know before sending it (#121). */
data class BulkScore(
    val id: String,
    val title: String,
    val pages: Int,
    val converted: ConvertedState = ConvertedState.NONE,
    /** Its newest draft is out of date (#120). Never set just because nothing was recorded about how it was made. */
    val outdated: Boolean = false,
    /** The person marked it as sheet music. False when its file type was never set. */
    val markedAsMusic: Boolean = true,
    /** An earlier attempt sent pages and didn't finish, so they may already have been billed once. */
    val sentBefore: Boolean = false,
    /** The journal of a finished draft of the whole score: saving it needs no new request. */
    val savedDraft: String? = null,
)

/** Why a file can't be part of a bulk conversion. */
enum class BulkSkipReason(val label: String) {
    NOT_A_PDF("Not a PDF"),
    NOT_MUSIC("Not marked as sheet music"),
    NOT_READY("Still being added"),
    MISSING("The file is missing"),
    UNKNOWN_PAGES("Its pages couldn't be counted"),
    ALREADY_QUEUED("Already being converted"),
}

data class BulkSkip(val id: String, val title: String, val reason: BulkSkipReason)

/** Everything the review screen shows: what can be converted and what is left out, and why. */
data class BulkPlan(val scores: List<BulkScore>, val skipped: List<BulkSkip>)

/** What starting a bulk conversion did. */
data class BulkStarted(
    /** New conversions that send pages. */
    val queued: Int,
    /** Drafts already on this device that only need saving. */
    val saving: Int,
    /** Scores whose state changed since the review, so nothing was sent for them. */
    val leftOut: Int,
)

/**
 * Prepares a library selection or Convert all for the shared [ConversionCoordinator] (#121). It only decides what to
 * submit: queueing, progress, retries and recovery all stay in the coordinator.
 */
class BulkConversions(
    private val library: LocalLibrary,
    private val versions: VersionDao,
    private val jobs: ConversionJobDao,
    private val coordinator: ConversionCoordinator,
    /** How each original's newest draft was made; tests replace it. */
    private val processing: suspend () -> Map<String, ScoreProcessing> = { library.scoreProcessing().first() },
) {
    /** Reviews [ids] in the order given, or every PDF on this device by title when null. */
    suspend fun plan(ids: List<String>?): BulkPlan = withContext(Dispatchers.IO) {
        val files = ids?.mapNotNull { library.get(it) }
            ?: library.allReady().filter { it.kind == FileKind.PDF }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        val ready = library.allReady().map { it.id }.toSet()
        val results = versions.allLinks()
            .filter { it.relation == PlayAlongSources.RELATION && it.fromId in ready }
            .groupBy({ it.toId }, { it.fromId })
        val history = jobs.observeJobs().first().filter { it.kind == ConversionKind.MUSICXML }
        val byResult = history.filter { it.resultFileId != null }.associateBy { it.resultFileId }
        val bySource = history.groupBy { it.sourceId }

        val made = processing()

        val scores = mutableListOf<BulkScore>()
        val skipped = mutableListOf<BulkSkip>()
        files.forEach { file ->
            val attempts = bySource[file.id].orEmpty()
            val reason = skipReason(file, attempts)
            if (reason != null) {
                skipped += BulkSkip(file.id, file.title, reason)
                return@forEach
            }
            val pages = checkNotNull(file.pdf?.pageCount)
            fun ConversionJobEntity.wholeScore() = startPage == 0 && pageCount >= pages
            val newest = made[file.id]
            /** Whether [draft] covers every page, or null when neither the draft nor its job says. */
            fun covers(draft: String): Boolean? =
                newest?.takeIf { it.musicXmlId == draft }?.provenance?.let { it.startPage == 0 && it.pageCount >= pages }
                    ?: byResult[draft]?.wholeScore()
            val drafts = results[file.id].orEmpty()
            val latest = attempts.maxByOrNull { it.createdAt }?.takeIf { it.state != ConversionState.COMPLETED }
            scores += BulkScore(
                id = file.id, title = file.title, pages = pages,
                converted = when {
                    drafts.isEmpty() -> ConvertedState.NONE
                    // An older draft that doesn't say counts as the whole score: never re-send on a guess.
                    drafts.any { covers(it) ?: true } -> ConvertedState.ALL_PAGES
                    else -> ConvertedState.SOME_PAGES
                },
                outdated = drafts.isNotEmpty() && newest?.status == ProcessingStatus.RECOMMENDED,
                markedAsMusic = file.role == ContentRole.SHEET_MUSIC,
                sentBefore = latest?.chargePossible == true,
                savedDraft = latest?.takeIf { it.draftAvailable && it.wholeScore() }?.journal,
            )
        }
        BulkPlan(scores, skipped)
    }

    /**
     * Submits the [chosen] scores as one batch, after the person approved sending them to [connection]. The library is
     * read again first, so a score that was converted, queued or removed since the review isn't sent.
     */
    suspend fun start(chosen: List<BulkScore>, connection: ApprovedConnection, convertAll: Boolean): BulkStarted {
        val now = plan(chosen.map { it.id }).scores.associateBy { it.id }
        val current = chosen.filter { now[it.id] == it }
        val (drafts, fresh) = current.partition { it.savedDraft != null }
        // A draft that can't be saved after all is left out: the person was told it wouldn't be sent again.
        val saving = drafts.count { coordinator.saveDraft(it.id, checkNotNull(it.savedDraft)) is RetryResult.Queued }
        val queued = if (fresh.isEmpty()) 0 else coordinator.submit(ConversionRequest(
            fresh.map { ConversionItem(it.id, it.title, 0, it.pages) }, connection, costApproved = true,
            origin = when {
                fresh.all { it.outdated } -> ConversionRequest.ORIGIN_RESCAN
                convertAll -> ConversionRequest.ORIGIN_CONVERT_ALL
                else -> ConversionRequest.ORIGIN_SELECTION
            },
            // Converted scores are only here because the person ticked them to be converted again.
            rescan = fresh.any { it.converted == ConvertedState.ALL_PAGES },
        )).queued.size
        return BulkStarted(queued, saving, chosen.size - queued - saving)
    }

    private fun skipReason(file: LocalFile, attempts: List<ConversionJobEntity>): BulkSkipReason? = when {
        file.kind != FileKind.PDF -> BulkSkipReason.NOT_A_PDF
        !ContentRole.isMusic(file.role) -> BulkSkipReason.NOT_MUSIC
        file.status != IngestStatus.READY -> BulkSkipReason.NOT_READY
        attempts.any { !it.state.finished } -> BulkSkipReason.ALREADY_QUEUED
        library.mediaFileOrUri(file).let { (path, uri) -> path?.isFile != true && uri == null } -> BulkSkipReason.MISSING
        (file.pdf?.pageCount ?: 0) <= 0 -> BulkSkipReason.UNKNOWN_PAGES
        else -> null
    }
}
