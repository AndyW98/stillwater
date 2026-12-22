package app.stillwater.ui.library

import android.content.Context
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.db.MusicLabelKind
import app.stillwater.source.FileCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SortOrder(val label: String) {
    NEWEST("Newest"), OLDEST("Oldest"), TITLE("Title A–Z"), LONGEST("Longest"), SHORTEST("Shortest"),
    LARGEST("Largest"), RECENTLY_WATCHED("Recently watched"),
}

enum class QuickFilter(val label: String) {
    ALL("All"), UNWATCHED("Unwatched"), IN_PROGRESS("In progress"), WATCHED("Watched"),
    FAVORITES("Favourites"), SHEET_MUSIC("Sheet music"), SHORT("Under 5 min"), LONG("Over 20 min"),
}

/**
 * Narrows sheet music by labels (#68): in [group] if one is chosen, and carrying any of the chosen [instruments] and any
 * of the chosen [genres] (Clarinet + Video Game Music shows clarinet scores of video game music), and likewise
 * [composers]. [favorites] keeps only favourite scores (#83).
 */
data class MusicFilter(
    val group: Long? = null, val instruments: Set<Long> = emptySet(), val genres: Set<Long> = emptySet(),
    val composers: Set<Long> = emptySet(), val favorites: Boolean = false,
) {
    val active: Boolean get() = this != MusicFilter()

    /** The chosen labels of [kind]. */
    fun chosen(kind: MusicLabelKind): Set<Long> = when (kind) {
        MusicLabelKind.GROUP -> setOfNotNull(group)
        MusicLabelKind.COMPOSER -> composers
        MusicLabelKind.INSTRUMENT -> instruments
        MusicLabelKind.GENRE -> genres
    }

    /** The same filter with [ids] as the chosen labels of [kind] (a group is one at a time: the last). */
    fun choosing(kind: MusicLabelKind, ids: Set<Long>): MusicFilter = when (kind) {
        MusicLabelKind.GROUP -> copy(group = ids.lastOrNull())
        MusicLabelKind.COMPOSER -> copy(composers = ids)
        MusicLabelKind.INSTRUMENT -> copy(instruments = ids)
        MusicLabelKind.GENRE -> copy(genres = ids)
    }

    fun matches(labels: Set<Long>, favorite: Boolean = false): Boolean =
        (!favorites || favorite) &&
            (group == null || group in labels) &&
            (composers.isEmpty() || labels.any { it in composers }) &&
            (instruments.isEmpty() || labels.any { it in instruments }) &&
            (genres.isEmpty() || labels.any { it in genres })

    /** Drops ids of labels that no longer exist (deleted, or hidden from the library). */
    fun keepOnly(ids: Set<Long>) =
        copy(group = group?.takeIf { it in ids }, instruments = instruments intersect ids, genres = genres intersect ids, composers = composers intersect ids)

    /** The same filter without label [id] (deleted or hidden). */
    fun without(id: Long) =
        copy(group = group?.takeIf { it != id }, instruments = instruments - id, genres = genres - id, composers = composers - id)
}

/** Kind chips show only when there is a choice to make, or a kind filter that needs clearing. */
fun showKindChips(kindsShown: Set<FileKind>, active: FileKind?): Boolean = kindsShown.size > 1 || active != null

enum class ViewMode { GRID, LIST }

data class ListOptions(
    val sort: SortOrder = SortOrder.NEWEST,
    val filter: QuickFilter = QuickFilter.ALL,
    val view: ViewMode = ViewMode.GRID,
    /** Null shows every kind. */
    val kind: FileKind? = null,
    /** Group, composer, instrument, genre and favourite filters, used with the Sheet music filter (#68). Not remembered between launches. */
    val music: MusicFilter = MusicFilter(),
) {
    /** Sorts and filters any source's cards the same way. Items still being added stay visible. */
    fun apply(cards: List<FileCard>): List<FileCard> {
        val filtered = cards.filter { c -> kind == null || c.kind == kind }.filter { c ->
            c.status != IngestStatus.READY || when (filter) {
                QuickFilter.ALL -> true
                QuickFilter.UNWATCHED -> !c.watched && !c.resumable
                QuickFilter.IN_PROGRESS -> c.resumable
                QuickFilter.WATCHED -> c.watched
                QuickFilter.FAVORITES -> c.favorite
                QuickFilter.SHEET_MUSIC -> c.role == app.stillwater.core.model.ContentRole.SHEET_MUSIC && music.matches(c.musicLabels, c.favorite)
                QuickFilter.SHORT -> (c.durationMs ?: Long.MAX_VALUE) < 5 * 60_000
                QuickFilter.LONG -> (c.durationMs ?: 0) > 20 * 60_000
            }
        }
        val title = compareBy<FileCard, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
        val cmp: Comparator<FileCard> = when (sort) {
            SortOrder.NEWEST -> compareByDescending<FileCard> { it.addedAt ?: 0L }
            SortOrder.OLDEST -> compareBy { it.addedAt ?: Long.MAX_VALUE }
            SortOrder.TITLE -> title
            SortOrder.LONGEST -> compareByDescending { it.durationMs ?: -1L }
            SortOrder.SHORTEST -> compareBy { it.durationMs ?: Long.MAX_VALUE }
            SortOrder.LARGEST -> compareByDescending { it.sizeBytes ?: -1L }
            SortOrder.RECENTLY_WATCHED -> compareByDescending { it.lastPlayedAt ?: 0L }
        }
        return filtered.sortedWith(cmp.then(title))
    }
}

/** Remembers sort/filter/view per device. */
class ViewPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("view", Context.MODE_PRIVATE)
    private val _options = MutableStateFlow(
        ListOptions(
            sort = runCatching { SortOrder.valueOf(prefs.getString("sort", "")!!) }.getOrDefault(SortOrder.NEWEST),
            filter = QuickFilter.ALL, // filters reset each launch so nothing seems "missing"
            view = runCatching { ViewMode.valueOf(prefs.getString("view", "")!!) }.getOrDefault(ViewMode.GRID),
        ),
    )
    val options: StateFlow<ListOptions> = _options.asStateFlow()

    fun update(change: (ListOptions) -> ListOptions) {
        val next = change(_options.value)
        prefs.edit().putString("sort", next.sort.name).putString("view", next.view.name).apply()
        _options.value = next
    }
}
