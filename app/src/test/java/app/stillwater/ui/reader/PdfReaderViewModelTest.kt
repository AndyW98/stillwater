package app.stillwater.ui.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import app.stillwater.source.OpenTarget
import kotlinx.coroutines.CoroutineScope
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
        var opened = 0
        var closed = false
        override fun open(fd: ParcelFileDescriptor): PdfDoc {
            opened++
            fail?.let { fd.close(); throw it }
            return object : PdfDoc {
                override val pageCount = pages
                override fun renderPage(index: Int, maxEdge: Int): Bitmap {
                    rendered += index to maxEdge
                    return Bitmap.createBitmap(maxEdge * 3 / 4, maxEdge, Bitmap.Config.ARGB_8888)
                }
                override fun close() { closed = true; fd.close() }
            }
        }
    }

    private fun target(lastPage: Int = 2, isRemote: Boolean = false): OpenTarget.Pdf {
        val f = tmp.newFile("doc.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        return OpenTarget.Pdf(Uri.fromFile(f).toString(), "Doc", lastPage, isRemote)
    }

    private fun TestScope.vm(pages: PdfPages, target: OpenTarget.Pdf = target(), saved: MutableList<Int> = mutableListOf()) =
        PdfReaderViewModel(target, pages, onPage = { saved += it }, io = dispatcher, saveScope = CoroutineScope(dispatcher))

    @Test fun `opens at the saved page`() = runTest(dispatcher) {
        val vm = vm(FakePages(5))
        assertEquals(ReaderState.Loading, vm.state.value)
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

    @Test fun `peer PDFs are not readable yet`() = runTest(dispatcher) {
        val pages = FakePages(5)
        val vm = vm(pages, target = target(isRemote = true))
        advanceUntilIdle()
        assertEquals(ReaderState.Error("Viewing PDFs from other devices isn't available yet", canRetry = false), vm.state.value)
        assertEquals(0, pages.opened)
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

    @Test fun `the saved page is clamped to the document`() = runTest(dispatcher) {
        val vm = vm(FakePages(3), target = target(lastPage = 9))
        advanceUntilIdle()
        assertEquals(ReaderState.Ready(3, 2), vm.state.value)
    }
}
