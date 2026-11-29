package app.stillwater.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.pdf.PrintedPdfDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PrintableVersion(
    val name: String,
    val pageCount: Int,
    val renderPage: suspend (Int) -> Bitmap,
)

/** The document holds printed output. Ownership of each source bitmap ends before the next render. */
internal suspend fun writeVersionPages(
    pageCount: Int,
    requested: Array<PageRange>,
    cancelled: () -> Boolean,
    renderPage: suspend (Int) -> Bitmap,
    drawPage: (Int, Bitmap) -> Unit,
): Array<PageRange> {
    val written = mutableListOf<PageRange>()
    for (index in 0 until pageCount) {
        if (cancelled()) throw CancellationException("Printing cancelled")
        if (requested.none { index in it.start..it.end }) continue
        val bitmap = renderPage(index)
        try {
            if (cancelled()) throw CancellationException("Printing cancelled")
            drawPage(index, bitmap)
        } finally {
            bitmap.recycle()
        }
        val last = written.lastOrNull()
        if (last != null && last.end + 1 == index) {
            written[written.lastIndex] = PageRange(last.start, index)
        } else {
            written += PageRange(index, index)
        }
    }
    return written.toTypedArray()
}

internal class VersionPrintAdapter(context: Context, private val version: PrintableVersion) : PrintDocumentAdapter() {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attributes: PrintAttributes? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onLayoutCancelled()
            return
        }
        attributes = newAttributes
        val info = PrintDocumentInfo.Builder(version.name)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(version.pageCount)
            .build()
        callback.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal,
        callback: WriteResultCallback,
    ) {
        val layout = attributes
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val written = try {
                ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                    withContext(Dispatchers.IO) {
                        if (cancellationSignal.isCanceled) throw CancellationException()
                        val doc = PrintedPdfDocument(context, checkNotNull(layout))
                        try {
                            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                            val count = writeVersionPages(version.pageCount, pages, { cancellationSignal.isCanceled }, version.renderPage) { index, bitmap ->
                                val page = doc.startPage(index)
                                try {
                                    val area = doc.pageContentRect
                                    val scale = minOf(area.width().toFloat() / bitmap.width, area.height().toFloat() / bitmap.height)
                                    val width = bitmap.width * scale
                                    val height = bitmap.height * scale
                                    val left = area.exactCenterX() - width / 2
                                    val top = area.exactCenterY() - height / 2
                                    page.canvas.drawBitmap(bitmap, null, RectF(left, top, left + width, top + height), paint)
                                } finally {
                                    doc.finishPage(page)
                                }
                            }
                            if (cancellationSignal.isCanceled) throw CancellationException()
                            doc.writeTo(output)
                            count
                        } finally {
                            doc.close()
                        }
                    }
                }
            } catch (_: CancellationException) {
                callback.onWriteCancelled()
                return@launch
            } catch (_: Exception) {
                callback.onWriteFailed("Couldn't print this version")
                return@launch
            }
            if (cancellationSignal.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(written)
        }
    }

    override fun onFinish() { scope.cancel() }
}
