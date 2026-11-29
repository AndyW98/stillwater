package app.stillwater.versions

import android.graphics.Bitmap
import android.graphics.Canvas
import app.stillwater.ingest.PdfDoc
import java.io.File

/**
 * Renders a PDF page with its version chain's ink on top: the original page, then each layer's strokes
 * for that page, root first. The original file is never touched. [drawStrokes] paints strokes onto the
 * canvas in bitmap pixels (a port: the real one wraps Ink's `CanvasStrokeRenderer`).
 *
 * Decoded layers are kept by file and modification time, so turning pages doesn't re-read them.
 */
class InkPageRenderer<S>(
    private val ink: InkStore<S>,
    private val drawStrokes: (Canvas, List<S>) -> Unit,
) {
    private val layers = HashMap<File, Pair<Long, Map<Int, List<S>>>>()

    /** [layers] are ink files ordered root to the viewed version. */
    fun render(doc: PdfDoc, page: Int, maxEdge: Int, layers: List<File>): Bitmap {
        var bitmap = doc.renderPage(page, maxEdge)
        val strokes = layers.map { strokesOf(it)[page].orEmpty() }.filter { it.isNotEmpty() }
        if (strokes.isEmpty()) return bitmap
        if (!bitmap.isMutable) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            bitmap.recycle()
            bitmap = copy
        }
        val canvas = Canvas(bitmap)
        strokes.forEach { drawStrokes(canvas, it) }
        return bitmap
    }

    private fun strokesOf(file: File): Map<Int, List<S>> = synchronized(layers) {
        val modified = file.lastModified()
        layers[file]?.takeIf { it.first == modified }?.second
            ?: try {
                ink.load(file)
            } catch (_: java.io.IOException) {
                emptyMap() // a damaged layer: show the page without it rather than no page at all
            }.also { layers[file] = modified to it }
    }
}
