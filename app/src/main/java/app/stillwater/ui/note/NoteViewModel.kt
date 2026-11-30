package app.stillwater.ui.note

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.versions.NoteVersions
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.io.InputStream

/** A note's text as read for display; [truncated] when the file is larger than the viewer reads. */
data class NoteText(val text: String, val truncated: Boolean) {
    companion object {
        const val MAX_BYTES = 1 shl 20

        /** Reads up to [limit] bytes as UTF-8 (bad bytes replaced). */
        fun read(input: InputStream, limit: Int = MAX_BYTES): NoteText {
            val buffer = ByteArray(limit + 1)
            var n = 0
            while (n < buffer.size) {
                val r = input.read(buffer, n, buffer.size - n)
                if (r < 0) break
                n += r
            }
            val truncated = n > limit
            return NoteText(buffer.decodeToString(0, minOf(n, limit)), truncated)
        }
    }
}

sealed interface NoteState {
    data object Loading : NoteState
    data class Ready(val text: String, val truncated: Boolean) : NoteState
    data class Error(val message: String) : NoteState
}

/**
 * One open Markdown note. Shows the newest available version by default (or the original); editing never changes
 * what it was opened from: [save] stores the draft as a new version on top of the one shown.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModel(
    private val fileId: String,
    private val versions: NoteVersions,
    private val readOriginal: suspend () -> NoteText,
) : ViewModel() {
    /** What the owner picked: nothing yet (follow the newest), the original, or a version id. */
    private sealed interface Choice {
        data object Newest : Choice
        data object Original : Choice
        data class Version(val id: String) : Choice
    }

    private val choice = MutableStateFlow<Choice>(Choice.Newest)

    val versionList: StateFlow<List<VersionNode>> = versions.observe(fileId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val selected: StateFlow<VersionNode?> = combine(versionList, choice) { list, c ->
        when (c) {
            Choice.Newest -> VersionTree.newest(list)
            Choice.Original -> null
            is Choice.Version -> list.firstOrNull { it.id == c.id } ?: VersionTree.newest(list)
        }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** What was loaded, and for which version (null: the original). */
    private val loaded = selected.mapLatest { node -> node?.id to load(node) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null to NoteState.Loading)

    /** A version just saved: its text is shown until that version itself has loaded. */
    private val justSaved = MutableStateFlow<Pair<String, String>?>(null)

    val state: StateFlow<NoteState> = combine(loaded, justSaved) { (id, l), saved ->
        if (saved != null && saved.first != id) NoteState.Ready(saved.second, truncated = false) else l
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NoteState.Loading)

    private val _editing = MutableStateFlow(false)
    val editing: StateFlow<Boolean> = _editing.asStateFlow()
    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    /** A save that failed, until shown. */
    val message: StateFlow<String?> = _message.asStateFlow()
    fun messageShown() { _message.value = null }

    /** This device's notes only, and not when the file was too large to read whole. */
    val canEdit: StateFlow<Boolean> = state.mapLatest { s -> versions.writable && s is NoteState.Ready && !s.truncated }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasChanges: StateFlow<Boolean> = combine(_editing, _draft, state) { e, d, s -> e && s is NoteState.Ready && d != s.text }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private suspend fun load(node: VersionNode?): NoteState = try {
        if (node == null) readOriginal().let { NoteState.Ready(it.text, it.truncated) }
        else NoteState.Ready(versions.read(node), truncated = false)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        NoteState.Error(if (node == null || node.local) "Couldn't read this note" else "${node.device} isn't available")
    }

    fun select(node: VersionNode?) {
        if (_editing.value) return
        justSaved.value = null
        choice.value = if (node == null) Choice.Original else Choice.Version(node.id)
    }

    fun startEditing() {
        val s = state.value as? NoteState.Ready ?: return
        if (!canEdit.value) return
        _draft.value = s.text
        _editing.value = true
    }

    fun updateDraft(text: String) { if (_editing.value) _draft.value = text }

    fun discard() { _editing.value = false }

    /** Stores the draft as a new version on top of the one shown, and shows it; nothing happens if it's unchanged. */
    suspend fun save(name: String?) {
        if (!_editing.value || _saving.value) return
        if (!hasChanges.value) { _editing.value = false; return }
        val text = _draft.value
        _saving.value = true
        try {
            val id = versions.save(fileId, selected.value?.ref, text, name)
            justSaved.value = id to text
            choice.value = Choice.Version(id)
            _editing.value = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _message.value = "Couldn't save this version"
        } finally {
            _saving.value = false
        }
    }
}
