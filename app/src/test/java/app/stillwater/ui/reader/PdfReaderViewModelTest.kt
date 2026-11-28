package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfReaderViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    /** A [pages]-page PDF (or a failure); records renders and whether it was closed. */
    private class FakePages(private val pages: Int, private val fail: Exception? = null) : PdfPages {
        val rendered = mutableListOf<Pair<Int, Int>>()
        val bitmaps = mutableListOf<Bitmap>()
        var opened = 0
        var closes = 0
        val closed get() = closes > 0
        /** Runs inside open(), after the document is opened (on the IO side). */
        var onOpen: () -> Unit = {}
        /** Runs inside renderPage(), before it returns. */
        var onRender: () -> Unit = {}
        override fun open(fd: ParcelFileDescriptor): PdfDoc {
            opened++
            fail?.let { fd.close(); throw it }
            return object : PdfDoc {
                override val pageCount = pages
                override fun renderPage(index: Int, maxEdge: Int): Bitmap {
                    rendered += index to maxEdge
                    onRender()
                    return Bitmap.createBitmap(maxEdge * 3 / 4, maxEdge, Bitmap.Config.ARGB_8888).also { bitmaps += it }
                }
                override fun close() { closes++; fd.close() }
            }.also { onOpen() }
        }
    }

    private fun target(lastPage: Int = 2, isRemote: Boolean = false): OpenTarget.Pdf {
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        return OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", lastPage, isRemote)
    }

    private fun TestScope.vm(pages: PdfPages, target: OpenTarget.Pdf = target(), saved: MutableList<Int> = mutableListOf()) =
        PdfReaderViewModel(target, pages, onPage = { saved += it }, io = dispatcher, saveScope = CoroutineScope(dispatcher))

    /** Stands in for [app.stillwater.source.PeerViewCache]: records fetches and releases. */
    private inner class FakeCopies(private val fail: Exception? = null) {
        val fetched = mutableListOf<Pair<String, String>>()
        val released = mutableListOf<String>()
        var beforeReturn: () -> Unit = {}
        suspend fun fetch(url: String, id: String, onProgress: (Float?) -> Unit): java.io.File {
            fetched += url to id
            onProgress(0.5f)
            kotlinx.coroutines.delay(100)
            fail?.let { throw it }
            beforeReturn()
            return tmp.newFile("$id.pdf").apply { writeBytes("%PDF-1.4 copy".toByteArray()) }
        }
        fun release(id: String) { released += id }
    }

    private fun TestScope.remoteVm(pages: PdfPages, copies: FakeCopies, lastPage: Int = 1): PdfReaderViewModel {
        var n = 0
        return PdfReaderViewModel(
            OpenTarget.Pdf("http://10.0.0.2:8765/api/v1/files/p1/stream", "Score", lastPage, isRemote = true),
            pages, onPage = {}, io = dispatcher, saveScope = CoroutineScope(dispatcher),
            fetchCopy = copies::fetch, releaseCopy = copies::release, newCopyId = { "copy${++n}" },
        )
    }

    @Test fun `opens at the saved page`() = runTest(dispatcher) {
        val vm = vm(FakePages(5))
        assertEquals(ReaderState.Loading(), vm.state.value)
        advanceUntilIdle()
        assertEquals(ReaderState.Ready(pageCount = 5, currentPage = 2), vm.state.value)
    }

    @Test fun `the visible page is saved once, a second after it settles`() = runTest(dispatcher) {
        val saved = mutableListOf<Int>()
        val vm = vm(FakePages(5), saved = saved)
        advanceUntilIdle()
        vm.onPageVisible(3)
        vm.onPageVisible(4)
        assertEquals(ReaderState.Ready(5, 4), vm.state.value)
        advanceTimeBy(999); runCurrent()
        assertEquals(emptyList<Int>(), saved)
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf(4), saved)
        advanceUntilIdle()
        assertEquals(listOf(4), saved)
    }

    @Test fun `closing saves a pending page and closes the document`() = runTest(dispatcher) {
        val saved = mutableListOf<Int>()
        val pages = FakePages(5)
        val vm = vm(pages, saved = saved)
        advanceUntilIdle()
        vm.onPageVisible(1)
        vm.close()
        advanceUntilIdle()
        assertEquals(listOf(1), saved)
        assertTrue(pages.closed)
    }

    @Test fun `a missing file is reported and can't be retried`() = runTest(dispatcher) {
        val vm = vm(FakePages(5, fail = FileNotFoundException("gone")))
        advanceUntilIdle()
        assertEquals(ReaderState.Error("This file is missing", canRetry = false), vm.state.value)
    }

    @Test fun `a file that vanished from disk is reported as missing`() = runTest(dispatcher) {
        val t = target()
        java.io.File(Uri.parse(t.uri).path!!).delete()
        val vm = vm(FakePages(5), target = t)
        advanceUntilIdle()
        assertEquals(ReaderState.Error("This file is missing", canRetry = false), vm.state.value)
    }

    @Test fun `other failures can be retried`() = runTest(dispatcher) {
        val pages = FakePages(5, fail = SecurityException("no"))
        val vm = vm(pages)
        advanceUntilIdle()
        assertEquals(ReaderState.Error("Couldn't open this PDF", canRetry = true), vm.state.value)
        vm.retry()
        advanceUntilIdle()
        assertEquals(2, pages.opened)
    }

    @Test fun `a peer PDF is read from a temporary copy that goes when the reader closes`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val copies = FakeCopies()
        val vm = remoteVm(pages, copies)
        runCurrent()
        assertEquals(ReaderState.Loading(0.5f), vm.state.value)
        advanceUntilIdle()
        assertEquals(listOf("http://10.0.0.2:8765/api/v1/files/p1/stream" to "copy1"), copies.fetched)
        assertEquals(ReaderState.Ready(5, 1), vm.state.value)
        assertEquals(emptyList<String>(), copies.released)
        vm.close()
        advanceUntilIdle()
        assertEquals(1, pages.closes)
        assertEquals(listOf("copy1"), copies.released)
    }

    @Test fun `a peer PDF that can't be fetched can be retried`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val copies = FakeCopies(fail = java.io.IOException("cut"))
        val vm = remoteVm(pages, copies)
        advanceUntilIdle()
        assertEquals(ReaderState.Error("Couldn't load this PDF from the other device", canRetry = true), vm.state.value)
        assertEquals(0, pages.opened)
        vm.retry()
        advanceUntilIdle()
        assertEquals(2, copies.fetched.size)
    }

    @Test fun `a copy fetched as the reader goes away is released`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val copies = FakeCopies()
        lateinit var vm: PdfReaderViewModel
        copies.beforeReturn = { vm.viewModelScope.cancel() }
        vm = remoteVm(pages, copies)
        advanceUntilIdle()
        assertEquals(0, pages.opened)
        assertEquals(listOf("copy1"), copies.released)
    }

    @Test fun `a document opened as the scope is cancelled is closed`() = runTest(dispatcher) {
        val pages = FakePages(5)
        lateinit var vm: PdfReaderViewModel
        pages.onOpen = { vm.viewModelScope.cancel() }
        vm = vm(pages)
        advanceUntilIdle()
        assertEquals(1, pages.opened)
        assertEquals(1, pages.closes)
    }

    @Test fun `closing while the document opens closes it exactly once`() = runTest(dispatcher) {
        val pages = FakePages(5)
        lateinit var vm: PdfReaderViewModel
        pages.onOpen = { vm.close() }
        vm = vm(pages)
        advanceUntilIdle()
        assertEquals(1, pages.opened)
        assertEquals(1, pages.closes)
        vm.close()
        advanceUntilIdle()
        assertEquals(1, pages.closes)
    }

    @Test fun `closing before the load starts opens nothing`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages)
        vm.close()
        advanceUntilIdle()
        assertEquals(0, pages.opened)
        assertEquals(0, pages.closes)
    }

    @Test fun `closing during a render waits for it, then closes the document once`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages)
        advanceUntilIdle()
        pages.onRender = { vm.close() }
        try {
            vm.acquirePage(0, 300)
            fail("expected the render to be abandoned")
        } catch (_: CancellationException) {
        }
        advanceUntilIdle()
        assertEquals(1, pages.closes)
        assertTrue(pages.bitmaps.all { it.isRecycled })
    }

    @Test fun `asking for a page after closing fails without rendering`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages)
        advanceUntilIdle()
        vm.close()
        advanceUntilIdle()
        try {
            vm.acquirePage(0, 300)
            fail("expected a failure")
        } catch (_: IllegalStateException) {
        }
        assertEquals(emptyList<Pair<Int, Int>>(), pages.rendered)
    }

    @Test fun `a closed reader reopens with a fresh document`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val t = target(lastPage = 2)
        val vm = vm(pages, target = t)
        advanceUntilIdle()
        vm.close()
        advanceUntilIdle()
        vm.reopen(t.copy(lastPage = 4))
        assertEquals(ReaderState.Loading(), vm.state.value)
        advanceUntilIdle()
        assertEquals(ReaderState.Ready(5, 4), vm.state.value)
        assertEquals(2, pages.opened)
        assertEquals(300, vm.acquirePage(0, 300).width)
        vm.releasePage(0, 300)
    }

    @Test fun `reopening a reader that is still open changes nothing`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val t = target(lastPage = 2)
        val vm = vm(pages, target = t)
        advanceUntilIdle()
        vm.onPageVisible(3)
        vm.reopen(t)
        advanceUntilIdle()
        assertEquals(ReaderState.Ready(5, 3), vm.state.value)
        assertEquals(1, pages.opened)
    }

    @Test fun `pages render at the requested width, once, from the cache after that`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages)
        advanceUntilIdle()
        val first = vm.acquirePage(0, 300)
        assertEquals(300, first.width) // re-rendered once its proportions were known
        val renders = pages.rendered.size
        assertSame(first, vm.acquirePage(0, 300))
        assertEquals(300, vm.acquirePage(1, 300).width)
        assertEquals(renders + 1, pages.rendered.size) // later pages use the known proportions
        vm.releasePage(0, 300); vm.releasePage(0, 300); vm.releasePage(1, 300)
    }

    @Test fun `renders a JPEG attachment through the open PDF port once`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages)
        advanceUntilIdle()
        val image = vm.renderForAi(2)
        assertTrue(image != null && image.isNotEmpty())
        assertEquals(listOf(2 to 1024), pages.rendered)
        assertEquals(1, pages.opened)
        assertTrue(pages.bitmaps.single().isRecycled)
        assertEquals(null, vm.renderForAi(20))
        vm.close()
        advanceUntilIdle()
    }

    @Test fun `the saved page is clamped to the document`() = runTest(dispatcher) {
        val vm = vm(FakePages(3), target = target(lastPage = 9))
        advanceUntilIdle()
        assertEquals(ReaderState.Ready(3, 2), vm.state.value)
    }
}
