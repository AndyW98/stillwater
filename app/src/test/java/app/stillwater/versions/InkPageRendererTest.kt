package app.stillwater.versions

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import app.stillwater.ingest.PdfDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InkPageRendererTest {
    @get:Rule val tmp = TemporaryFolder()

    private val doc = object : PdfDoc {
        override val pageCount = 3
        override fun renderPage(index: Int, maxEdge: Int): Bitmap =
            Bitmap.createBitmap(maxEdge, maxEdge, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        override fun close() {}
    }

    /** Layers by file; strings stand in for strokes (Ink's native code can't load on the JVM). */
    private class FakeInk(val layers: Map<java.io.File, Map<Int, List<String>>>) : InkStore<String> {
        var loads = 0
        override fun save(path: java.io.File, strokes: Map<Int, List<String>>) = error("not used")
        override fun load(path: java.io.File): Map<Int, List<String>> { loads++; return layers[path] ?: emptyMap() }
    }

    @Test fun `draws each layer's strokes for the page, root first`() {
        val root = tmp.newFile("root.ink")
        val child = tmp.newFile("child.ink")
        val r0 = "root-0"; val c0 = "child-0"; val c1 = "child-1"; val other = "root-1"
        val ink = FakeInk(mapOf(root to mapOf(0 to listOf(r0), 1 to listOf(other)), child to mapOf(0 to listOf(c0, c1))))
        val calls = mutableListOf<List<String>>()
        val renderer = InkPageRenderer(ink) { _: Canvas, strokes -> calls += strokes }

        val bitmap = renderer.render(doc, 0, 100, listOf(root, child))

        assertEquals(listOf(listOf(r0), listOf(c0, c1)), calls)
        assertEquals(100, bitmap.width)
    }

    @Test fun `a page with no ink renders only the PDF`() {
        val root = tmp.newFile("root.ink")
        val ink = FakeInk(mapOf(root to mapOf(1 to listOf("root-1"))))
        val calls = mutableListOf<List<String>>()
        val renderer = InkPageRenderer(ink) { _, strokes -> calls += strokes }

        renderer.render(doc, 0, 64, listOf(root))
        renderer.render(doc, 2, 64, emptyList())

        assertTrue(calls.isEmpty())
    }

    @Test fun `layers are read once and again only when their file changes`() {
        val root = tmp.newFile("root.ink")
        val ink = FakeInk(mapOf(root to mapOf(0 to listOf("r"), 1 to listOf("r1"))))
        val renderer = InkPageRenderer(ink) { _, _ -> }
        renderer.render(doc, 0, 32, listOf(root))
        renderer.render(doc, 1, 32, listOf(root))
        assertEquals(1, ink.loads)
        root.setLastModified(root.lastModified() + 5_000)
        renderer.render(doc, 0, 32, listOf(root))
        assertEquals(2, ink.loads)
    }

    @Test fun `an immutable page bitmap is copied before ink goes on it`() {
        val immutable = object : PdfDoc {
            override val pageCount = 1
            override fun renderPage(index: Int, maxEdge: Int): Bitmap =
                Bitmap.createBitmap(IntArray(maxEdge * maxEdge) { Color.WHITE }, maxEdge, maxEdge, Bitmap.Config.ARGB_8888)
            override fun close() {}
        }
        val root = tmp.newFile("root.ink")
        val renderer = InkPageRenderer(FakeInk(mapOf(root to mapOf(0 to listOf("r"))))) { c, _ -> c.drawColor(Color.RED) }
        val out = renderer.render(immutable, 0, 16, listOf(root))
        assertTrue(out.isMutable)
        assertEquals(16, out.width)
    }
}
