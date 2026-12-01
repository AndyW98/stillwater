package app.stillwater.ui.reader

import android.graphics.Canvas
import android.graphics.Matrix
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #61: strokes are stored in page units and must be drawn with the page-to-pixel scale applied to the canvas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InkTransformTest {
    private fun values(m: Matrix) = FloatArray(9).also(m::getValues)

    @Test fun `page units scale to the page's pixel width`() {
        val m = pageToPixels(1800f)
        assertEquals(1.8f, values(m)[Matrix.MSCALE_X], 1e-6f)
        assertEquals(1.8f, values(m)[Matrix.MSCALE_Y], 1e-6f)
    }

    /** Records the transform calls (Robolectric's canvas doesn't track its matrix). */
    private class RecordingCanvas : Canvas() {
        val calls = mutableListOf<String>()
        var scale = 1f
        override fun save(): Int { calls += "save"; return 7 }
        override fun concat(matrix: Matrix?) { calls += "concat"; scale *= FloatArray(9).also { matrix!!.getValues(it) }[Matrix.MSCALE_X] }
        override fun restoreToCount(saveCount: Int) { calls += "restore:$saveCount"; scale = 1f }
    }

    @Test fun `strokes are drawn with the scale applied to the canvas, which is restored after`() {
        val canvas = RecordingCanvas()
        var during = 0f
        withTransform(canvas, pageToPixels(1800f)) { during = canvas.scale; canvas.calls += "draw" }
        assertEquals(1.8f, during, 1e-6f)
        assertEquals(listOf("save", "concat", "draw", "restore:7"), canvas.calls)
    }

    @Test fun `the canvas is restored even if drawing fails`() {
        val canvas = RecordingCanvas()
        runCatching { withTransform(canvas, pageToPixels(500f)) { error("boom") } }
        assertEquals("restore:7", canvas.calls.last())
    }
}
