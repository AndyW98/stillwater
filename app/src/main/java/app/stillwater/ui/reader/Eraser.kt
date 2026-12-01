package app.stillwater.ui.reader

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot

/** What the one eraser tool does: remove whole strokes, or only the part that is rubbed. */
enum class EraserMode(val label: String, val hint: String) {
    STROKE("Stroke eraser", "Removes the whole stroke you touch"),
    PARTIAL("Partial eraser", "Removes only the part you rub"),
}

/** Reach of the partial eraser, in page units ([PAGE_UNITS] across the page), so it is the same at any zoom. */
enum class EraserSize(val label: String, val radius: Float) {
    SMALL("Small", 5f), MEDIUM("Medium", 12f), LARGE("Large", 28f),
}

/** The stroke eraser's reach, in page units. */
const val STROKE_ERASER_RADIUS = 8f

/** Remembers the last-used eraser mode and size per device. */
class EraserPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("eraser", Context.MODE_PRIVATE)
    private val _mode = MutableStateFlow(runCatching { EraserMode.valueOf(prefs.getString("mode", "")!!) }.getOrDefault(EraserMode.STROKE))
    private val _size = MutableStateFlow(runCatching { EraserSize.valueOf(prefs.getString("size", "")!!) }.getOrDefault(EraserSize.MEDIUM))
    val mode: StateFlow<EraserMode> = _mode.asStateFlow()
    val size: StateFlow<EraserSize> = _size.asStateFlow()

    fun setMode(mode: EraserMode) { prefs.edit().putString("mode", mode.name).apply(); _mode.value = mode }
    fun setSize(size: EraserSize) { prefs.edit().putString("size", size.name).apply(); _size.value = size }
}

/** Geometry for the partial eraser, on plain numbers so it can be tested without Ink's native library. */
object EraserGeometry {
    /**
     * Which runs of the points ([xs], [ys]) survive an eraser of [radius] at ([x], [y]): the points outside it,
     * split wherever a removed point or a segment crossing the eraser lies between them. Null when the eraser
     * touches nothing (so the stroke is left exactly as it was).
     */
    fun survivingRuns(xs: FloatArray, ys: FloatArray, x: Float, y: Float, radius: Float): List<IntRange>? {
        val n = xs.size
        if (n == 0) return null
        val inside = BooleanArray(n) { hypot(xs[it] - x, ys[it] - y) <= radius }
        val cutAfter = BooleanArray(n) { it < n - 1 && segmentDistance(xs[it], ys[it], xs[it + 1], ys[it + 1], x, y) <= radius }
        if (inside.none { it } && cutAfter.none { it }) return null
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (i in 0 until n) {
            if (inside[i]) {
                if (start >= 0) runs += start until i
                start = -1
                continue
            }
            if (start < 0) start = i
            if (cutAfter[i]) { runs += start..i; start = -1 }
        }
        if (start >= 0) runs += start until n
        return runs
    }

    private fun segmentDistance(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
