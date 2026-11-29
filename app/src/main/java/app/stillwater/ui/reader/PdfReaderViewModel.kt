package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import app.stillwater.versions.InkPageRenderer
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionRef
import app.stillwater.versions.VersionTree
import app.stillwater.versions.Versions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface ReaderState {
    /** [progress] 0..1 while a peer's PDF is being copied here (null = unknown or not copying). */
    data class Loading(val progress: Float? = null) : ReaderState
    /** [currentPage] is 0-based. */
    data class Ready(val pageCount: Int, val currentPage: Int) : ReaderState
    data class Error(val message: String, val canRetry: Boolean) : ReaderState
}

/**
 * Owns one open PDF for the reader so the document and the page survive rotation. Pages render
 * off the main thread, one at a time (a [PdfDoc] isn't thread-safe), into a small [PageCache].
 * The page the reader rests on is reported to [onPage] a second after it settles and on [close].
 *
 * A peer's PDF ([OpenTarget.Pdf.isRemote]) is first copied to a temporary file with [fetchCopy]
 * (PdfRenderer needs a seekable file) and that copy is given back with [releaseCopy] on close.
 * It never enters the library.
 *
 * With [versions] (a file on this device), the reader also draws: strokes ([S], Ink's strokes in the app) go
 * into a [draft] over the [selected] version (the newest by default) and become a new version on
 * [saveVersion], after [AUTOSAVE_IDLE_MS] without drawing, on switching versions, or on [close].
 */
class PdfReaderViewModel<S>(
    target: OpenTarget.Pdf,
    private val pages: PdfPages,
    private val onPage: suspend (Int) -> Unit,
    /** Opens [OpenTarget.Pdf.uri] for reading; the default handles file:// URIs only. */
    private val openFd: (String) -> ParcelFileDescriptor = ::openFileUri,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Outlives the ViewModel, so the save on close isn't cancelled with it. */
    private val saveScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Copies a peer's PDF (url, copy id, progress) to a local file; see `PeerViewCache.fetch`. */
    private val fetchCopy: suspend (String, String, (Float?) -> Unit) -> File = { _, _, _ ->
        throw UnsupportedOperationException("Viewing PDFs from other devices isn't set up")
    },
    /** Deletes the copy [fetchCopy] made under that id. */
    private val releaseCopy: (String) -> Unit = {},
    private val newCopyId: () -> String = { UUID.randomUUID().toString() },
    /** The library file being read; with [versions] only. */
    private val fileId: String? = null,
    /** Null: no drawing or versions (a peer's PDF). */
    private val versions: Versions<S>? = null,
    /** Draws saved ink on the pages; null renders the bare PDF. */
    private val renderer: InkPageRenderer<S>? = null,
) : ViewModel() {

    var target: OpenTarget.Pdf = target
        private set

    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var doc: PdfDoc? = null
    private val renderLock = Mutex()
    private val cache = PageCache()
    private var closed = false
    private var loadJob: Job? = null
    /** The temporary copy of a peer's PDF this reader holds, if any. */
    private var copyId: String? = null

    /** Long edge ÷ width of the pages rendered so far (A4 portrait until one has been). */
    private var aspect = SQRT_2

    private var savedPage: Int? = null
    private var saveJob: Job? = null

    // ---- versions and drawing ----

    /** Which version to show: the newest (default), the original, or a chosen one. */
    private sealed interface Choice {
        data object Newest : Choice
        data object Original : Choice
        data class Pick(val id: String) : Choice
    }

    private val choice = MutableStateFlow<Choice>(Choice.Newest)

    /** Every version of this file, from this device and others. */
    val versionList: StateFlow<List<VersionNode>> =
        (if (versions != null && fileId != null) versions.observe(fileId) else flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The version on screen; null is the original. */
    val selected: StateFlow<VersionNode?> = combine(versionList, choice) { list, c -> resolve(list, c) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** "Needs <device>" when the selected version's ink can't be drawn (a base is on an offline device). */
    val needs: StateFlow<String?> = combine(versionList, selected) { list, node -> node?.let { needsLabel(it, list) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _draft = MutableStateFlow<Map<Int, List<S>>>(emptyMap())
    /** Strokes drawn since the last save, per 0-based page. */
    val draft: StateFlow<Map<Int, List<S>>> = _draft.asStateFlow()

    private val editLock = Any()
    private val undoStack = ArrayDeque<Map<Int, List<S>>>()
    private val redoStack = ArrayDeque<Map<Int, List<S>>>()
    private val _canUndo = MutableStateFlow(false)
    private val _canRedo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val versionSaveLock = Mutex()
    private var idleSave: Job? = null

    /** Whether this reader can draw and keep versions. */
    val canDraw: Boolean get() = versions != null && fileId != null

    init { load() }

    fun addStroke(page: Int, stroke: S) = edit { it + (page to it[page].orEmpty() + stroke) }

    /** Removes this page's draft strokes that [hit] matches (saved versions never change). */
    fun erase(page: Int, hit: (S) -> Boolean) {
        val strokes = _draft.value[page] ?: return
        if (strokes.none(hit)) return
        edit { d ->
            val left = d[page].orEmpty().filterNot(hit)
            if (left.isEmpty()) d - page else d + (page to left)
        }
    }

    fun undo() = step(from = undoStack, to = redoStack)

    fun redo() = step(from = redoStack, to = undoStack)

    private fun edit(change: (Map<Int, List<S>>) -> Map<Int, List<S>>) {
        synchronized(editLock) {
            undoStack.addLast(_draft.value)
            redoStack.clear()
            _draft.value = change(_draft.value)
            publishHistory()
        }
        restartIdleSave()
    }

    private fun step(from: ArrayDeque<Map<Int, List<S>>>, to: ArrayDeque<Map<Int, List<S>>>) {
        synchronized(editLock) {
            val previous = from.removeLastOrNull() ?: return
            to.addLast(_draft.value)
            _draft.value = previous
            publishHistory()
        }
        restartIdleSave()
    }

    private fun publishHistory() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    private fun restartIdleSave() {
        idleSave?.cancel()
        if (!canDraw) return
        idleSave = viewModelScope.launch {
            delay(AUTOSAVE_IDLE_MS)
            saveScope.launch { saveDraft(null) }
        }
    }

    /** Saves the draft as a new version (named, or unnamed when [name] is blank) on top of the selected one. */
    fun saveVersion(name: String?) {
        idleSave?.cancel()
        val drawn = _draft.value // what was on the page when Save was pressed
        saveScope.launch { saveDraft(name, drawn) }
    }

    /** Shows [node] (null: the original); unsaved ink is first saved on the version it was drawn on. */
    fun select(node: VersionNode?) {
        idleSave?.cancel()
        saveScope.launch {
            saveDraft(null)
            choice.value = node?.let { Choice.Pick(it.id) } ?: Choice.Original
        }
    }

    /** Saves the draft, or the part of [only] still in it (an earlier save may have taken the rest). */
    private suspend fun saveDraft(name: String?, only: Map<Int, List<S>>? = null): Unit = versionSaveLock.withLock {
        val v = versions ?: return
        val file = fileId ?: return
        val current = _draft.value
        val strokes = if (only == null) current else current.keepOnly(only)
        if (strokes.isEmpty()) return
        val id = try {
            withContext(NonCancellable) { v.save(file, parentRef(), strokes, name) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return // the draft stays; the next save tries again
        }
        choice.value = Choice.Pick(id)
        // Keep the saved strokes in the draft until the new version is on screen, so they never blink out.
        withTimeoutOrNull(SHOW_SAVED_TIMEOUT_MS) { selected.first { it?.id == id } }
        synchronized(editLock) {
            // Strokes drawn while saving stay in the draft, now on top of the new version.
            _draft.value = _draft.value.minusStrokes(strokes)
            undoStack.clear()
            redoStack.clear()
            publishHistory()
        }
    }

    /** What a new version grows from: the version on screen. A just-saved one may not be listed yet. */
    private fun parentRef(): VersionRef? = when (val c = choice.value) {
        Choice.Original -> null
        Choice.Newest -> VersionTree.newest(versionList.value)?.ref
        is Choice.Pick -> versionList.value.firstOrNull { it.id == c.id }?.ref ?: VersionRef.Local(c.id)
    }

    private fun resolve(list: List<VersionNode>, c: Choice): VersionNode? = when (c) {
        Choice.Original -> null
        Choice.Newest -> VersionTree.newest(list)
        is Choice.Pick -> list.firstOrNull { it.id == c.id } ?: VersionTree.newest(list)
    }

    /** Ink files to draw for [node], root first; none for the original or a version that can't be drawn. */
    private fun layersFor(node: VersionNode?): List<File> {
        val v = versions ?: return emptyList()
        node ?: return emptyList()
        val chain = VersionTree.chain(node, versionList.value) ?: return emptyList()
        return chain.mapNotNull { v.layerFile(it) }
    }

    private fun load() {
        _state.value = ReaderState.Loading()
        copyId?.let(releaseCopy)
        val copy = if (target.isRemote) newCopyId() else null
        copyId = copy
        val t = target
        loadJob = viewModelScope.launch {
            var opened: PdfDoc? = null
            try {
                val uri = if (copy == null) t.uri else try {
                    val file = fetchCopy(t.uri, copy) { p -> _state.value = ReaderState.Loading(p) }
                    Uri.fromFile(file).toString()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _state.value = ReaderState.Error("Couldn't load this PDF from the other device", canRetry = true)
                    return@launch
                }
                // Assigned inside, so a document opened as this coroutine is cancelled is still closed below.
                withContext(io) { opened = pages.open(openFd(uri)) }
                val d = opened!!
                if (closed) return@launch // close() cancelled this load; the finally closes d
                doc = d
                opened = null
                _state.value = if (d.pageCount <= 0) {
                    ReaderState.Error("This PDF has no pages", canRetry = false)
                } else {
                    savedPage = t.lastPage
                    ReaderState.Ready(d.pageCount, t.lastPage.coerceIn(0, d.pageCount - 1))
                }
            } catch (e: CancellationException) {
                // The reader went away mid-load: give back a copy nobody will read.
                copy?.let(releaseCopy)
                throw e
            } catch (_: FileNotFoundException) {
                _state.value = ReaderState.Error("This file is missing", canRetry = false)
            } catch (_: Exception) {
                _state.value = ReaderState.Error("Couldn't open this PDF", canRetry = true)
            } finally {
                opened?.let { runCatching { it.close() } }
            }
        }
    }

    /**
     * Opens the reader again after [close] (the ViewModel is kept per file, so leaving and coming
     * back reuses it), at [target]'s page. Does nothing while it is still open.
     */
    fun reopen(target: OpenTarget.Pdf) {
        if (!closed) return
        closed = false
        this.target = target
        aspect = SQRT_2
        savedPage = null
        load()
    }

    fun retry() {
        if ((_state.value as? ReaderState.Error)?.canRetry == true) load()
    }

    /** The page now filling most of the screen; saved once it has stayed put for a second. */
    fun onPageVisible(index: Int) {
        val ready = _state.value as? ReaderState.Ready ?: return
        val page = index.coerceIn(0, ready.pageCount - 1)
        if (page == ready.currentPage) return
        _state.value = ready.copy(currentPage = page)
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            save(page)
        }
    }

    private suspend fun save(page: Int) {
        if (page == savedPage) return
        withContext(NonCancellable) { runCatching { onPage(page) } }
        savedPage = page
    }

    /**
     * Page [index] rendered [widthPx] wide (long edge capped at [MAX_EDGE_PX]), held for display
     * until [releasePage]. Must be called from the main thread.
     */
    suspend fun acquirePage(index: Int, widthPx: Int, version: VersionNode? = null): Bitmap {
        check(!closed) { "The reader is closed" }
        val key = PageCache.Key(index, widthPx, version?.id)
        val bitmap = cache[key] ?: render(index, widthPx, layersFor(version)).also {
            if (closed) { it.recycle(); throw CancellationException("The reader closed") }
            cache.put(key, it)
        }
        cache.pin(key)
        return bitmap
    }

    fun releasePage(index: Int, widthPx: Int, version: VersionNode? = null) = cache.unpin(PageCache.Key(index, widthPx, version?.id))

    /** Renders an attachment from the reader's current document, using its existing PDF port. */
    suspend fun renderForAi(page: Int, maxEdge: Int = 1024): ByteArray? = renderLock.withLock {
        val document = doc ?: return@withLock null
        if (closed || page !in 0 until document.pageCount) return@withLock null
        withContext(io) {
            val bitmap = document.renderPage(page, maxEdge.coerceIn(4, MAX_EDGE_PX))
            try {
                val bytes = java.io.ByteArrayOutputStream()
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes)) bytes.toByteArray() else null
            } finally {
                bitmap.recycle()
            }
        }
    }

    private suspend fun render(index: Int, widthPx: Int, layers: List<File>): Bitmap = renderLock.withLock {
        val d = doc ?: throw IllegalStateException("The PDF isn't open")
        var out: Bitmap? = null
        fun renderAt(edge: Int) = renderer?.render(d, index, edge, layers) ?: d.renderPage(index, edge)
        try {
            withContext(io) {
                var bmp = renderAt(edgeFor(widthPx))
                val pageAspect = max(bmp.width, bmp.height).toFloat() / bmp.width
                val capped = max(bmp.width, bmp.height) >= MAX_EDGE_PX
                aspect = pageAspect
                // First page of a new shape came out the wrong width: render it again at the right size.
                if (!capped && abs(bmp.width - widthPx) > widthPx * WIDTH_TOLERANCE) {
                    bmp.recycle()
                    bmp = renderAt(edgeFor(widthPx))
                }
                out = bmp
            }
            out!!
        } catch (e: CancellationException) {
            out?.recycle() // rendered, but nobody is waiting for it any more
            throw e
        }
    }

    /** Strokes are compared by identity: two strokes can look the same. */
    private fun Map<Int, List<S>>.filterStrokes(other: Map<Int, List<S>>, keep: Boolean): Map<Int, List<S>> =
        mapNotNull { (page, list) ->
            val theirs = other[page].orEmpty()
            list.filter { s -> theirs.any { it === s } == keep }.takeIf { it.isNotEmpty() }?.let { page to it }
        }.toMap()

    private fun Map<Int, List<S>>.keepOnly(other: Map<Int, List<S>>) = filterStrokes(other, keep = true)

    private fun Map<Int, List<S>>.minusStrokes(other: Map<Int, List<S>>) = filterStrokes(other, keep = false)

    private fun needsLabel(node: VersionNode, all: List<VersionNode>): String? {
        if (VersionTree.chain(node, all) != null) return null
        return "Needs " + (VersionTree.blocker(node, all)?.device ?: "another device")
    }

    private fun edgeFor(widthPx: Int) = (widthPx * aspect).roundToInt().coerceIn(1, MAX_EDGE_PX)

    /** Saves the current page and releases the document, its bitmaps and any temporary copy. Idempotent. */
    fun close() {
        if (closed) return
        closed = true
        saveJob?.cancel()
        idleSave?.cancel()
        // Leaving with unsaved ink keeps it as an unnamed version.
        if (_draft.value.isNotEmpty()) saveScope.launch { saveDraft(null) }
        val loading = loadJob
        loading?.cancel()
        val page = (_state.value as? ReaderState.Ready)?.currentPage
        val d = doc
        doc = null
        val copy = copyId
        copyId = null
        saveScope.launch {
            if (page != null && page != savedPage) runCatching { onPage(page) }
            loading?.join() // a cancelled load closes what it opened
            // Wait for a render in flight before closing the document under it.
            renderLock.withLock { runCatching { d?.close() } }
            copy?.let { runCatching { releaseCopy(it) } }
        }
        cache.clear()
    }

    override fun onCleared() = close()

    companion object {
        const val SAVE_DEBOUNCE_MS = 1_000L
        /** Unsaved ink becomes an unnamed version after this long without drawing (owner decision). */
        const val AUTOSAVE_IDLE_MS = 120_000L
        private const val SHOW_SAVED_TIMEOUT_MS = 2_000L
        const val MAX_EDGE_PX = 2048
        private const val SQRT_2 = 1.4142135f
        private const val WIDTH_TOLERANCE = 0.02f

        private fun openFileUri(uri: String): ParcelFileDescriptor {
            val path = Uri.parse(uri).takeIf { it.scheme == "file" }?.path
                ?: throw IllegalArgumentException("Not a file URI: $uri")
            return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }
}
