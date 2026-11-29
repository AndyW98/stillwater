package app.stillwater.versions

import android.graphics.Bitmap
import android.graphics.Canvas
import app.stillwater.ingest.PdfDoc
import app.stillwater.ingest.PdfPages
import java.io.File

/**
 * Renders a PDF page with its version chain's ink on top: the original page, then each layer's strokes
 * for that page, root first. The original file is never touched. [drawStrokes] paints strokes onto the
 * canvas in bitmap pixels (a port: the real one wraps Ink's `CanvasStrokeRenderer`).
 */
class InkPageRenderer<S>(
    @Suppress("unused") private val pages: PdfPages,
    private val ink: InkStore<S>,
    private val drawStrokes: (Canvas, List<S>) -> Unit,
) {
    /** [layers] are ink files ordered root to the viewed version. */
    fun render(doc: PdfDoc, page: Int, maxEdge: Int, layers: List<File>): Bitmap {
        val bitmap = doc.renderPage(page, maxEdge)
        val canvas = Canvas(bitmap)
        for (layer in layers) {
            val strokes = ink.load(layer)[page].orEmpty()
            if (strokes.isNotEmpty()) drawStrokes(canvas, strokes)
        }
        return bitmap
    }
}
