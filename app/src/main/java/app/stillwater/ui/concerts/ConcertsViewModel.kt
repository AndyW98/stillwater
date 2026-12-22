package app.stillwater.ui.concerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.concerts.Concert
import app.stillwater.concerts.ConcertEligibility
import app.stillwater.concerts.ConcertLibrary
import app.stillwater.concerts.ConcertPiece
import app.stillwater.concerts.ConcertSchedule
import app.stillwater.concerts.ProgrammeItem
import app.stillwater.concerts.ProgrammeOrder
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.LocalFile
import app.stillwater.data.local.LocalLibrary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The Concerts view and a concert's programme editor (#28, #64). Editing happens here, never in Concert Mode.
 * [today] decides what is past; tests inject it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConcertsViewModel(
    private val concerts: ConcertLibrary,
    library: LocalLibrary,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    /** Upcoming (soonest first, undated last) and past (most recent first). */
    val schedule: StateFlow<ConcertSchedule> = concerts.concerts().map { ConcertSchedule.split(it, today()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConcertSchedule(emptyList(), emptyList()))

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    // ---- the concert being edited ----

    private val _open = MutableStateFlow<Long?>(null)

    /** Shows concert [id] in the editor. */
    fun open(id: Long) { _open.value = id }

    val concert: StateFlow<Concert?> = _open.flatMapLatest { id -> id?.let(concerts::concert) ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The performance order, the divider, then Unordered: the rows the editor drags. */
    val programme: StateFlow<List<ProgrammeItem>> = _open
        .flatMapLatest { id -> id?.let(concerts::pieces) ?: flowOf(emptyList()) }
        .map { ProgrammeOrder.items(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf(ProgrammeItem.Divider))

    /** Scores on this device that can be added, not already in the open concert. */
    val candidates: StateFlow<List<LocalFile>> = combine(library.visibleVideos(FolderFilter.All), programme) { files, items ->
        val inConcert = items.map { it.key }.toSet()
        files.filter { f ->
            f.status == IngestStatus.READY && f.id !in inConcert && ConcertEligibility.canAdd(f.kind, f.mimeType, f.role)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What each score can be found by besides its title, for the search in Add pieces (#83). */
    val searchNames: StateFlow<Map<String, List<String>>> = library.searchNames()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Creates a concert; [then] gets its id (not called for a blank name). */
    fun create(name: String, date: LocalDate?, venue: String?, notes: String?, then: (Long) -> Unit = {}) = viewModelScope.launch {
        concerts.create(name, date, venue, notes)?.let(then) ?: _messages.send("Give the concert a name")
    }

    fun update(id: Long, name: String, date: LocalDate?, venue: String?, notes: String?) = viewModelScope.launch {
        if (!concerts.update(id, name, date, venue, notes)) _messages.send("Give the concert a name")
    }

    /** Deletes the concert; its scores stay in the library. */
    fun delete(id: Long) = viewModelScope.launch { concerts.delete(id) }

    /** Saves the editor's rows after a drag or a move between sections. */
    fun arrange(items: List<ProgrammeItem>) {
        val id = _open.value ?: return
        val (ordered, unordered) = ProgrammeOrder.split(items)
        viewModelScope.launch { concerts.arrange(id, ordered, unordered) }
    }

    /** Moves a piece between the performance order and Unordered (the menu alternative to dragging). */
    fun moveToSection(fileId: String, ordered: Boolean) = arrange(ProgrammeOrder.toSection(programme.value, fileId, ordered))

    /** Takes a piece out of the programme; the file stays in the library. */
    fun remove(piece: ConcertPiece) {
        val id = _open.value ?: return
        viewModelScope.launch { concerts.remove(id, listOf(piece.fileId)) }
    }

    /** Adds picked scores at the end of the performance order (no copies: they're links to the library files). */
    fun addPieces(fileIds: Collection<String>) {
        val id = _open.value ?: return
        viewModelScope.launch {
            concerts.add(id, fileIds, ordered = true)
            _messages.send(if (fileIds.size == 1) "Added 1 piece" else "Added ${fileIds.size} pieces")
        }
    }
}
