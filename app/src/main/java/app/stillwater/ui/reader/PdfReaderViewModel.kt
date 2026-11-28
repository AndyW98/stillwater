package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
 */
class PdfReaderViewModel(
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

    init { load() }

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
    suspend fun acquirePage(index: Int, widthPx: Int): Bitmap {
        check(!closed) { "The reader is closed" }
        val key = PageCache.Key(index, widthPx)
        val bitmap = cache[key] ?: render(index, widthPx).also {
            if (closed) { it.recycle(); throw CancellationException("The reader closed") }
            cache.put(key, it)
        }
        cache.pin(key)
        return bitmap
    }

    fun releasePage(index: Int, widthPx: Int) = cache.unpin(PageCache.Key(index, widthPx))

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

    private suspend fun render(index: Int, widthPx: Int): Bitmap = renderLock.withLock {
        val d = doc ?: throw IllegalStateException("The PDF isn't open")
        var out: Bitmap? = null
        try {
            withContext(io) {
                var bmp = d.renderPage(index, edgeFor(widthPx))
                val pageAspect = max(bmp.width, bmp.height).toFloat() / bmp.width
                val capped = max(bmp.width, bmp.height) >= MAX_EDGE_PX
                aspect = pageAspect
                // First page of a new shape came out the wrong width: render it again at the right size.
                if (!capped && abs(bmp.width - widthPx) > widthPx * WIDTH_TOLERANCE) {
                    bmp.recycle()
                    bmp = d.renderPage(index, edgeFor(widthPx))
                }
                out = bmp
            }
            out!!
        } catch (e: CancellationException) {
            out?.recycle() // rendered, but nobody is waiting for it any more
            throw e
        }
    }

    private fun edgeFor(widthPx: Int) = (widthPx * aspect).roundToInt().coerceIn(1, MAX_EDGE_PX)

    /** Saves the current page and releases the document, its bitmaps and any temporary copy. Idempotent. */
    fun close() {
        if (closed) return
        closed = true
        saveJob?.cancel()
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
