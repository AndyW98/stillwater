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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface ReaderState {
    data object Loading : ReaderState
    /** [currentPage] is 0-based. */
    data class Ready(val pageCount: Int, val currentPage: Int) : ReaderState
    data class Error(val message: String, val canRetry: Boolean) : ReaderState
}

/**
 * Owns one open PDF for the reader so the document and the page survive rotation. Pages render
 * off the main thread, one at a time (a [PdfDoc] isn't thread-safe), into a small [PageCache].
 * The page the reader rests on is reported to [onPage] a second after it settles and on [close].
 */
class PdfReaderViewModel(
    val target: OpenTarget.Pdf,
    private val pages: PdfPages,
    private val onPage: suspend (Int) -> Unit,
    /** Opens [OpenTarget.Pdf.uri] for reading; the default handles file:// URIs only. */
    private val openFd: (String) -> ParcelFileDescriptor = ::openFileUri,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Outlives the ViewModel, so the save on close isn't cancelled with it. */
    private val saveScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ViewModel() {

    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading)
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var doc: PdfDoc? = null
    private val renderLock = Mutex()
    private val cache = PageCache()
    private var closed = false

    /** Long edge ÷ width of the pages rendered so far (A4 portrait until one has been). */
    private var aspect = SQRT_2

    private var savedPage: Int? = null
    private var saveJob: Job? = null

    init { load() }

    private fun load() {
        if (target.isRemote) {
            _state.value = ReaderState.Error("Viewing PDFs from other devices isn't available yet", canRetry = false)
            return
        }
        _state.value = ReaderState.Loading
        viewModelScope.launch {
            _state.value = try {
                val opened = withContext(io) { pages.open(openFd(target.uri)) }
                if (closed) { opened.close(); return@launch }
                doc = opened
                if (opened.pageCount <= 0) {
                    ReaderState.Error("This PDF has no pages", canRetry = false)
                } else {
                    val start = target.lastPage.coerceIn(0, opened.pageCount - 1)
                    savedPage = target.lastPage
                    ReaderState.Ready(opened.pageCount, start)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileNotFoundException) {
                ReaderState.Error("This file is missing", canRetry = false)
            } catch (_: Exception) {
                ReaderState.Error("Couldn't open this PDF", canRetry = true)
            }
        }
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
        val key = PageCache.Key(index, widthPx)
        val bitmap = cache[key] ?: render(index, widthPx).also {
            if (closed) { it.recycle(); throw CancellationException("The reader closed") }
            cache.put(key, it)
        }
        cache.pin(key)
        return bitmap
    }

    fun releasePage(index: Int, widthPx: Int) = cache.unpin(PageCache.Key(index, widthPx))

    private suspend fun render(index: Int, widthPx: Int): Bitmap = renderLock.withLock {
        val d = doc ?: throw IllegalStateException("The PDF isn't open")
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
            bmp
        }
    }

    private fun edgeFor(widthPx: Int) = (widthPx * aspect).roundToInt().coerceIn(1, MAX_EDGE_PX)

    /** Saves the current page and releases the document and its bitmaps. Idempotent. */
    fun close() {
        if (closed) return
        closed = true
        saveJob?.cancel()
        val page = (_state.value as? ReaderState.Ready)?.currentPage
        val d = doc
        doc = null
        saveScope.launch {
            if (page != null && page != savedPage) runCatching { onPage(page) }
            // Wait for a render in flight before closing the document under it.
            renderLock.withLock { runCatching { d?.close() } }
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
