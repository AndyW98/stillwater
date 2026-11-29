package app.stillwater.versions

import android.graphics.Bitmap
import android.graphics.Canvas
import app.stillwater.ingest.PdfDoc
import java.io.File

/** A version's ink layer file. */
data class LayerFile(val versionId: String, val file: File?)

/**
 * Renders a PDF page with its version chain's ink on top: the original page, then each layer's strokes
 * for that page, root first, leaving out strokes that a later version in the chain (or [render]'s unsaved
 * `erased`) erased. The original file is never touched. [drawStrokes] paints strokes onto the canvas in
 * bitmap pixels (a port: the real one wraps Ink's `CanvasStrokeRenderer`).
 *
 * Decoded layers are kept by file and modification time, so turning pages doesn't re-read them.
 */
class InkPageRenderer<S>(
    private val ink: InkStore<S>,
    private val drawStrokes: (Canvas, List<S>) -> Unit,
) {
    private val cache = HashMap<File, Pair<Long, InkLayer<S>>>()

    /** [layers] are ordered root to the viewed version. */
    fun render(doc: PdfDoc, page: Int, maxEdge: Int, layers: List<LayerFile>, erased: Collection<StrokeRef> = emptyList(), peerInk: Map<String, InkLayer<S>> = emptyMap()): Bitmap {
        var bitmap = doc.renderPage(page, maxEdge)
        val visible = visibleStrokes(page, layers, erased, peerInk)
        if (visible.isEmpty()) return bitmap
        if (!bitmap.isMutable) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            bitmap.recycle()
            bitmap = copy
        }
        val canvas = Canvas(bitmap)
        // One call per layer, in chain order.
        visible.groupBy({ it.first.versionId }, { it.second }).values.forEach { drawStrokes(canvas, it) }
        return bitmap
    }

    /** The chain's strokes still showing on [page], root first, with where each is saved. */
    fun visibleStrokes(page: Int, layers: List<LayerFile>, erased: Collection<StrokeRef> = emptyList(), peerInk: Map<String, InkLayer<S>> = emptyMap()): List<Pair<StrokeRef, S>> {
        val decoded = layers.map { it.versionId to (it.file?.let(::layerOf) ?: peerInk.getValue(it.versionId)) }
        val gone = HashSet(erased)
        decoded.forEach { (_, layer) -> layer.erased[page]?.let(gone::addAll) }
        return decoded.flatMap { (id, layer) ->
            layer.strokes[page].orEmpty().mapIndexedNotNull { i, s -> StrokeRef(id, i).takeIf { it !in gone }?.let { it to s } }
        }
    }

    private fun layerOf(file: File): InkLayer<S> = synchronized(cache) {
        val modified = file.lastModified()
        cache[file]?.takeIf { it.first == modified }?.second
            ?: try {
                ink.load(file)
            } catch (_: java.io.IOException) {
                InkLayer() // a damaged layer: show the page without it rather than no page at all
            }.also { cache[file] = modified to it }
    }
}
