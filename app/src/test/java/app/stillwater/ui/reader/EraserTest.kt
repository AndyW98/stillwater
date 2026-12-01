package app.stillwater.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EraserTest {
    private fun runs(xs: List<Float>, ys: List<Float>, x: Float, y: Float, r: Float) =
        EraserGeometry.survivingRuns(xs.toFloatArray(), ys.toFloatArray(), x, y, r)

    @Test fun `points within reach are removed and the rest split into runs`() {
        val xs = List(10) { it.toFloat() }
        assertEquals(listOf(0..3, 7..9), runs(xs, List(10) { 0f }, 5f, 0f, 1f))
    }

    @Test fun `an eraser that touches nothing returns null`() {
        assertNull(runs(listOf(0f, 1f, 2f), listOf(0f, 0f, 0f), 10f, 10f, 1f))
        assertNull(runs(emptyList(), emptyList(), 0f, 0f, 1f))
    }

    @Test fun `a long segment crossing the eraser between two far points is cut`() {
        assertEquals(listOf(0..0, 1..1), runs(listOf(0f, 100f), listOf(0f, 0f), 50f, 2f, 5f))
        assertNull(runs(listOf(0f, 100f), listOf(0f, 0f), 50f, 20f, 5f))
    }

    @Test fun `erasing everything leaves no runs`() {
        assertEquals(emptyList<IntRange>(), runs(listOf(0f, 1f), listOf(0f, 0f), 0.5f, 0f, 3f))
    }

    @Test fun `the eraser mode and size persist across launches, defaulting to the stroke eraser`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = EraserPrefs(context)
        assertEquals(EraserMode.STROKE, first.mode.value)
        assertEquals(EraserSize.MEDIUM, first.size.value)
        first.setMode(EraserMode.PARTIAL)
        first.setSize(EraserSize.LARGE)
        val reopened = EraserPrefs(context)
        assertEquals(EraserMode.PARTIAL, reopened.mode.value)
        assertEquals(EraserSize.LARGE, reopened.size.value)
    }
}
