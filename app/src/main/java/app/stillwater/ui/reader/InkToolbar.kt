package app.stillwater.ui.reader

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Matrix
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.ImmutableVec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.InkStroke

/** Strokes are stored in page units: the page is this wide whatever size it is shown at. */
const val PAGE_UNITS = 1000f

/** Ink colours are part of the drawing, not the theme, so they are fixed values. */
enum class InkTool(val argb: Int, val label: String) {
    PEN_BLACK(0xFF1B1B1F.toInt(), "Black pen"),
    PEN_RED(0xFFD32F2F.toInt(), "Red pen"),
    PEN_BLUE(0xFF1565C0.toInt(), "Blue pen"),
    HIGHLIGHTER(0x66FFD54F, "Highlighter"),
    ERASER(0, "Eraser"),
}

/**
 * How the reader draws strokes and takes new ones. The app's uses `androidx.ink`; tests and screenshots use a
 * fake with plain values, because Ink's native library doesn't load on the JVM.
 */
interface InkCanvas<S> {
    /** Paints [strokes] (page units) onto [canvas] for a page [pageWidthPx] wide. */
    fun draw(canvas: Canvas, strokes: List<S>, pageWidthPx: Float)

    /** Whether [stroke] passes within [radius] of ([x], [y]), all in page units. */
    fun hits(stroke: S, x: Float, y: Float, radius: Float): Boolean

    /**
     * The pieces of [stroke] left once the part within [radius] of ([x], [y]) (page units) is rubbed out: each
     * contiguous run of remaining input becomes a stroke with the same brush. Empty when nothing is left, null when
     * the eraser doesn't touch the stroke.
     */
    fun splitOutside(stroke: S, x: Float, y: Float, radius: Float): List<S>?

    /**
     * Captures strokes over one page. A stylus always draws; a finger only when [fingerDraws], otherwise its
     * touches fall through so the pages still scroll. Coordinates are page units.
     */
    @Composable
    fun Input(
        tool: InkTool, fingerDraws: Boolean, onStroke: (S) -> Unit, onErase: (Float, Float) -> Unit, modifier: Modifier,
        /** true when an erase gesture starts (pen down), false when it ends; groups it into one undo step. */
        onEraseGesture: (Boolean) -> Unit = {},
    )
}

/** Page units → pixels for a page [pageWidthPx] wide (strokes are stored in page units, [PAGE_UNITS] across). */
fun pageToPixels(pageWidthPx: Float): Matrix =
    Matrix().apply { (pageWidthPx / PAGE_UNITS).let { setScale(it, it) } }

/** Runs [block] with [transform] applied to [canvas], then restores it. */
internal inline fun withTransform(canvas: Canvas, transform: Matrix, block: () -> Unit) {
    val saved = canvas.save()
    canvas.concat(transform)
    try { block() } finally { canvas.restoreToCount(saved) }
}

/** [InkCanvas] on Jetpack Ink: low-latency in-progress strokes in an [InProgressStrokesView]. */
class AndroidInkCanvas : InkCanvas<InkStroke> {
    private val renderer by lazy { CanvasStrokeRenderer.create() }

    override fun draw(canvas: Canvas, strokes: List<InkStroke>, pageWidthPx: Float) {
        val toPx = pageToPixels(pageWidthPx)
        // CanvasStrokeRenderer only uses the transform to pick detail: it "will not be applied to the canvas in any
        // way" (its docs). Without applying it ourselves, a finished stroke was drawn in page units as pixels, so
        // it jumped and changed size the moment the pen lifted (#61).
        withTransform(canvas, toPx) { strokes.forEach { renderer.draw(canvas, it, toPx) } }
    }

    override fun hits(stroke: InkStroke, x: Float, y: Float, radius: Float): Boolean =
        stroke.shape.computeCoverageIsGreaterThan(ImmutableBox.fromTwoPoints(ImmutableVec(x - radius, y - radius), ImmutableVec(x + radius, y + radius)), 0f)

    override fun splitOutside(stroke: InkStroke, x: Float, y: Float, radius: Float): List<InkStroke>? {
        // Cheap reject first: the stroke's outline is nowhere near the eraser.
        if (!hits(stroke, x, y, radius)) return null
        val inputs = stroke.inputs
        val points = List(inputs.size) { inputs.populate(it, StrokeInput()) }
        val runs = EraserGeometry.survivingRuns(
            FloatArray(points.size) { points[it].x }, FloatArray(points.size) { points[it].y }, x, y, radius,
        ) ?: return null
        return runs.map { run ->
            val batch = MutableStrokeInputBatch()
            run.forEach { batch.add(points[it]) }
            InkStroke(stroke.brush, batch)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // drawing surface; the toolbar offers the accessible controls
    @Composable
    override fun Input(
        tool: InkTool, fingerDraws: Boolean, onStroke: (InkStroke) -> Unit, onErase: (Float, Float) -> Unit, modifier: Modifier,
        onEraseGesture: (Boolean) -> Unit,
    ) {
        val gesture by rememberUpdatedState(onEraseGesture)
        val currentTool by rememberUpdatedState(tool)
        val finger by rememberUpdatedState(fingerDraws)
        val stroke by rememberUpdatedState(onStroke)
        val erase by rememberUpdatedState(onErase)
        AndroidView(modifier = modifier, factory = { context ->
            InProgressStrokesView(context).apply {
                addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
                    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, InkStroke>) {
                        strokes.values.forEach { stroke(it) }
                        removeFinishedStrokes(strokes.keys)
                    }
                })
                var active: InProgressStrokeId? = null
                var pointer = 0
                var erasing = false
                setOnTouchListener { _, e ->
                    val toUnits = PAGE_UNITS / width.coerceAtLeast(1)
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            val type = e.getToolType(0)
                            val stylus = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER
                            if (!stylus && !finger) return@setOnTouchListener false
                            parent?.requestDisallowInterceptTouchEvent(true)
                            pointer = e.getPointerId(0)
                            // The stylus's eraser end or its button held down erase too.
                            erasing = currentTool == InkTool.ERASER || type == MotionEvent.TOOL_TYPE_ERASER ||
                                (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                            if (erasing) {
                                gesture(true)
                                erase(e.x * toUnits, e.y * toUnits)
                            } else {
                                val toWorld = Matrix().apply { setScale(toUnits, toUnits) }
                                active = startStroke(e, pointer, brushFor(currentTool), toWorld)
                            }
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val index = e.findPointerIndex(pointer)
                            if (index >= 0 && erasing) {
                                for (h in 0 until e.historySize) erase(e.getHistoricalX(index, h) * toUnits, e.getHistoricalY(index, h) * toUnits)
                                erase(e.getX(index) * toUnits, e.getY(index) * toUnits)
                            } else if (index >= 0) {
                                active?.let { addToStroke(e, pointer, it) }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            active?.let { finishStroke(e, pointer, it) }
                            active = null
                            if (erasing) { gesture(false); erasing = false }
                            true
                        }
                        // A second finger (a pinch) or a cancelled gesture: drop the stroke in progress.
                        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                            active?.let { cancelStroke(it, e) }
                            active = null
                            if (erasing) { gesture(false); erasing = false }
                            true
                        }
                        else -> true
                    }
                }
            }
        })
    }

    private fun brushFor(tool: InkTool): Brush = when (tool) {
        InkTool.HIGHLIGHTER -> Brush.createWithColorIntArgb(StockBrushes.highlighter(), tool.argb, 18f, 0.1f)
        else -> Brush.createWithColorIntArgb(StockBrushes.pressurePen(), tool.argb, 2.5f, 0.1f)
    }
}

/** Pens, highlighter, eraser, undo/redo and Save version, in a row under the top bar. */
@Composable
fun InkToolbar(
    tool: InkTool,
    onTool: (InkTool) -> Unit,
    eraserMode: EraserMode,
    eraserSize: EraserSize,
    onEraserMode: (EraserMode) -> Unit,
    onEraserSize: (EraserSize) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    canSave: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onCollapse: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(Sw.Card).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (pen in listOf(InkTool.PEN_BLACK, InkTool.PEN_RED, InkTool.PEN_BLUE)) {
            IconToggleButton(checked = tool == pen, onCheckedChange = { onTool(pen) }) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(Color(pen.argb))
                        .then(if (tool == pen) Modifier.border(2.dp, Sw.Accent, CircleShape) else Modifier.border(1.dp, Sw.TextMuted, CircleShape)),
                )
            }
        }
        ToolButton(InkTool.HIGHLIGHTER, tool, onTool) { Icon(Icons.Rounded.BorderColor, it) }
        ToolButton(InkTool.ERASER, tool, onTool) { Icon(Icons.Rounded.AutoFixNormal, it) }
        EraserMenu(tool == InkTool.ERASER, eraserMode, eraserSize, { onTool(InkTool.ERASER); onEraserMode(it) }, { onTool(InkTool.ERASER); onEraserSize(it) })
        IconButton(onClick = onUndo, enabled = canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
        IconButton(onClick = onRedo, enabled = canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
        TextButton(onClick = onSave, enabled = canSave) { Text("Save version") }
        IconButton(onClick = onCollapse) { Icon(Icons.Rounded.ExpandLess, "Hide drawing tools") }
    }
}

/** The eraser's mode (and, for the partial eraser, size) menu; the button names the mode in use. */
@Composable
private fun EraserMenu(active: Boolean, mode: EraserMode, size: EraserSize, onMode: (EraserMode) -> Unit, onSize: (EraserSize) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                if (mode == EraserMode.STROKE) "Stroke" else "Partial · ${size.label}",
                color = if (active) Sw.Accent else Sw.TextMuted,
            )
            Icon(Icons.Rounded.ArrowDropDown, "Eraser mode", Modifier.size(18.dp), tint = if (active) Sw.Accent else Sw.TextMuted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in EraserMode.entries) {
                DropdownMenuItem(
                    text = { Column { Text(m.label); Text(m.hint, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim) } },
                    leadingIcon = { if (m == mode) Icon(Icons.Rounded.Check, "Selected") else Spacer(Modifier.size(24.dp)) },
                    onClick = { onMode(m); open = false },
                )
            }
            if (mode == EraserMode.PARTIAL) {
                HorizontalDivider()
                for (sz in EraserSize.entries) {
                    DropdownMenuItem(
                        text = { Text("${sz.label} eraser size") },
                        leadingIcon = { if (sz == size) Icon(Icons.Rounded.Check, "Selected") else Spacer(Modifier.size(24.dp)) },
                        onClick = { onSize(sz); open = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolButton(tool: InkTool, selected: InkTool, onTool: (InkTool) -> Unit, icon: @Composable (String) -> Unit) {
    IconToggleButton(checked = selected == tool, onCheckedChange = { onTool(tool) }) {
        Box(
            Modifier.clip(CircleShape).background(if (selected == tool) Sw.AccentDeep else Color.Transparent).padding(6.dp),
        ) { icon(tool.label) }
    }
}

/** Asks for an optional name; an empty one saves an unnamed version. */
@Composable
fun SaveVersionDialog(onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save version") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name (optional)") }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim().ifEmpty { null }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
