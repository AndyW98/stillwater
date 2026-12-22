package app.stillwater.ui.convert

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.conversions.BulkConversions
import app.stillwater.conversions.BulkPlan
import app.stillwater.conversions.BulkScore
import app.stillwater.conversions.BulkStarted
import app.stillwater.conversions.ConvertedState
import app.stillwater.score.approvedForScores
import app.stillwater.ui.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which of the reviewed scores are listed. */
enum class BulkFilter(val label: String) {
    NOT_CONVERTED("Not yet converted"),
    /** Only scores #120 recommends converting again; one whose conversion was never recorded isn't called outdated. */
    OUTDATED("Outdated only"),
    ALL("All scores");

    fun lists(score: BulkScore): Boolean = when (this) {
        NOT_CONVERTED -> score.converted != ConvertedState.ALL_PAGES
        OUTDATED -> score.outdated
        ALL -> true
    }
}

/** The review before a bulk conversion (#121). Nothing is sent until [BulkConvertViewModel.start]. */
data class BulkReview(
    val convertAll: Boolean = false,
    /** Null while the library is being read. */
    val plan: BulkPlan? = null,
    val connection: AiConnectionEntity? = null,
    val filter: BulkFilter = BulkFilter.NOT_CONVERTED,
    val ticked: Set<String> = emptySet(),
    val starting: Boolean = false,
    val error: String? = null,
) {
    val listed: List<BulkScore> = plan?.scores.orEmpty().filter(filter::lists)
    /** Converted scores the default filter leaves out. */
    val alreadyConverted: Int =
        if (filter == BulkFilter.NOT_CONVERTED) plan?.scores.orEmpty().size - listed.size else 0
    /** What starting would convert: only scores that are both listed and ticked. */
    val chosen: List<BulkScore> = listed.filter { it.id in ticked }
    /** Pages that would be sent. A saved draft sends none. */
    val pagesToSend: Int = chosen.filter { it.savedDraft == null }.sumOf { it.pages }
    val canStart: Boolean get() = chosen.isNotEmpty() && connection != null && !starting

    companion object {
        /**
         * Ticked at first: scores with no complete conversion yet. Convert all leaves PDFs whose type was never set
         * unticked, because they may be books or other documents and sending them could cost money.
         */
        fun firstTicks(plan: BulkPlan, convertAll: Boolean): Set<String> = plan.scores
            .filter { it.converted != ConvertedState.ALL_PAGES && (!convertAll || it.markedAsMusic) }
            .map { it.id }.toSet()
    }
}

class BulkConvertViewModel(
    private val bulk: BulkConversions,
    private val findConnection: suspend () -> AiConnectionEntity?,
    private val aiEnabled: () -> Boolean,
) : ViewModel() {
    private val _review = MutableStateFlow(BulkReview())
    val review: StateFlow<BulkReview> = _review.asStateFlow()
    private var request: Screen.BulkConvert? = null

    /** Reads the library for [screen]. Showing the same screen again (after a rotation) keeps the choices made. */
    fun open(screen: Screen.BulkConvert) {
        if (request == screen) return
        request = screen
        _review.value = BulkReview(convertAll = screen.ids == null)
        viewModelScope.launch {
            try {
                val connection = findConnection()
                val plan = bulk.plan(screen.ids)
                if (request == screen) _review.update {
                    it.copy(plan = plan, connection = connection, ticked = BulkReview.firstTicks(plan, it.convertAll))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == screen) _review.update { it.copy(plan = BulkPlan(emptyList(), emptyList()), error = "Couldn't read your library. Go back and try again.") }
            }
        }
    }

    fun setFilter(filter: BulkFilter) = _review.update { it.copy(filter = filter) }

    fun setTicked(id: String, on: Boolean) = _review.update { it.copy(ticked = if (on) it.ticked + id else it.ticked - id) }

    /** Ticks or unticks every listed score. */
    fun setAllTicked(on: Boolean) = _review.update { r ->
        val listed = r.listed.map { it.id }.toSet()
        r.copy(ticked = if (on) r.ticked + listed else r.ticked - listed)
    }

    /** The person confirmed: queues the chosen scores, once, then calls [onStarted]. */
    fun start(onStarted: (BulkStarted) -> Unit) {
        val review = _review.value
        val connection = review.connection
        if (!review.canStart || connection == null) return
        if (!aiEnabled()) {
            _review.update { it.copy(error = "Turn on AI in Settings before converting.") }
            return
        }
        _review.update { it.copy(starting = true, error = null) }
        viewModelScope.launch {
            try {
                val started = bulk.start(review.chosen, connection.approvedForScores(), review.convertAll)
                _review.update { it.copy(starting = false) }
                onStarted(started)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _review.update { it.copy(starting = false, error = "Stillwater couldn't queue these scores. Check Downloads › Conversions, then try again.") }
            }
        }
    }
}

/** What to say once a bulk conversion was queued. */
internal fun BulkStarted.message(): String = listOfNotNull(
    when {
        queued > 0 -> "Converting ${scores(queued)}"
        saving > 0 -> null
        else -> "Nothing was queued"
    },
    if (saving > 0) "Saving ${if (saving == 1) "1 finished draft" else "$saving finished drafts"}" else null,
    if (leftOut > 0) "Left out ${scores(leftOut)} that changed since the review" else null,
).joinToString(". ")

internal fun scores(n: Int) = if (n == 1) "1 score" else "$n scores"
internal fun pages(n: Int) = if (n == 1) "1 page" else "$n pages"
