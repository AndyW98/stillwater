package app.stillwater.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.AppContainer
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import app.stillwater.ingest.IngestRequest
import app.stillwater.source.SourceEntry
import app.stillwater.source.SourceId
import app.stillwater.source.VideoCard
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Library : Screen
    data class Player(val source: SourceId, val videoId: String) : Screen
    data object Settings : Screen
}

data class PickedFile(val uri: String, val displayName: String?)

/** Shell-level state: navigation, selected source/folder/search, and library actions. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(private val c: AppContainer) : ViewModel() {

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Library))
    val screen: StateFlow<Screen> = _stack.map { it.last() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Screen.Library)

    fun open(screen: Screen) { _stack.value = _stack.value + screen }
    fun back(): Boolean {
        if (_stack.value.size <= 1) return false
        _stack.value = _stack.value.dropLast(1)
        return true
    }

    val sources: StateFlow<List<SourceEntry>> = c.sources.entries

    private val _selected = MutableStateFlow<SourceId>(SourceId.ThisDevice)
    private val _filter = MutableStateFlow<FolderFilter>(FolderFilter.All)
    private val _query = MutableStateFlow("")

    /** Falls back to this device if the selected peer disappears from the allowlist. */
    val selected: StateFlow<SourceId> = combine(_selected, sources) { sel, list ->
        if (list.any { it.id == sel }) sel else SourceId.ThisDevice
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SourceId.ThisDevice)

    val filter: StateFlow<FolderFilter> = _filter.asStateFlow()
    val query: StateFlow<String> = _query.asStateFlow()

    val folders: StateFlow<FolderOverview?> = selected
        .flatMapLatest { id -> c.sources.source(id)?.folders() ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val videos: StateFlow<List<VideoCard>?> = combine(selected, _filter, _query) { s, f, q -> Triple(s, f, q) }
        .flatMapLatest { (s, f, q) ->
            val src = c.sources.source(s) ?: return@flatMapLatest flowOf(emptyList())
            src.videos(f, q) as Flow<List<VideoCard>?>
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    fun selectSource(id: SourceId) {
        if (_selected.value != id) {
            _selected.value = id
            _filter.value = FolderFilter.All
            _query.value = ""
        }
        if (screen.value != Screen.Library) _stack.value = listOf(Screen.Library)
    }

    fun selectFolder(filter: FolderFilter) { _filter.value = filter }
    fun setQuery(q: String) { _query.value = q }

    // ---- ingest (this device only) ----

    fun addLink(url: String, folderId: Long?) = launchReporting {
        c.localLibrary.ingest(IngestRequest.Link(url, folderId))
        "Adding video…"
    }

    fun addFiles(files: List<PickedFile>, keepInPlace: Boolean, folderId: Long?) = launchReporting {
        files.forEach { f ->
            c.localLibrary.ingest(IngestRequest.File(f.uri, keepInPlace, folderId, f.displayName))
        }
        if (files.size == 1) "Adding video…" else "Adding ${files.size} videos…"
    }

    fun retry(id: String) = launchReporting { c.localLibrary.retry(id); null }

    // ---- folders (this device only) ----

    fun createFolder(name: String) = launchReporting {
        val id = c.localLibrary.createFolder(name)
        _filter.value = FolderFilter.InFolder(id)
        null
    }

    fun renameFolder(id: Long, name: String) = launchReporting { c.localLibrary.renameFolder(id, name); null }

    fun deleteFolder(id: Long) = launchReporting {
        c.localLibrary.deleteFolder(id)
        if (_filter.value == FolderFilter.InFolder(id)) _filter.value = FolderFilter.All
        "Folder deleted; its videos moved to Unsorted"
    }

    private fun launchReporting(block: suspend () -> String?) {
        viewModelScope.launch {
            try {
                block()?.let { _messages.send(it) }
            } catch (e: Exception) {
                _messages.send(e.message ?: "Something went wrong")
            }
        }
    }
}
