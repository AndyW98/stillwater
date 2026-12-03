package app.stillwater.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stillwater.recording.LevelAdvice
import app.stillwater.recording.MeterState
import app.stillwater.ui.theme.Sw

/** Where the meter turns amber and red, on its decibel scale (about -12 dBFS and -3 dBFS). */
internal const val METER_WARM = 0.8f
internal const val METER_HOT = 0.95f

/** A horizontal level meter: current peak bar, thin average bar and a peak-hold tick. Colours come from Sw tokens. */
@Composable
internal fun LevelMeter(state: MeterState, modifier: Modifier = Modifier) {
    val track = Sw.CardHigh
    val ok = Sw.Accent
    val warm = Sw.Warning
    val hot = Sw.Danger
    val tick = Sw.Text
    val percent = (state.level * 100).toInt()
    Canvas(
        modifier.fillMaxWidth().height(14.dp).semantics { contentDescription = "Input level $percent percent" },
    ) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, size = size, cornerRadius = radius)
        fun colorAt(position: Float) = when {
            state.clipped || position >= METER_HOT -> hot
            position >= METER_WARM -> warm
            else -> ok
        }
        val levelWidth = size.width * state.level
        if (levelWidth > 0f) {
            drawRoundRect(colorAt(state.level), size = Size(levelWidth, size.height), cornerRadius = radius)
        }
        val averageWidth = size.width * state.average
        if (averageWidth > 0f) {
            drawRoundRect(
                tick.copy(alpha = 0.35f), topLeft = Offset(0f, size.height * 0.35f),
                size = Size(averageWidth, size.height * 0.3f), cornerRadius = radius,
            )
        }
        if (state.held > 0f) {
            val x = (size.width * state.held).coerceAtMost(size.width - 3.dp.toPx())
            drawRect(tick, topLeft = Offset(x, 0f), size = Size(3.dp.toPx(), size.height))
        }
    }
}

/** The sticky "too loud" notice and, for the Sound check, advice on the level. Null when there is nothing to say. */
internal fun meterNotice(state: MeterState, soundCheck: Boolean): String? = when {
    state.clipped -> "Clipping: the input is too loud. Lower the volume or move back."
    soundCheck && state.advice() == LevelAdvice.TOO_QUIET -> "Quiet: move closer or raise the input level."
    soundCheck && state.advice() == LevelAdvice.GOOD -> "Level is good."
    else -> null
}

@Composable
internal fun LevelMeterWithNotice(state: MeterState, soundCheck: Boolean, onAcknowledge: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        LevelMeter(state)
        meterNotice(state, soundCheck)?.let { notice ->
            val clipped = state.clipped
            Text(
                if (clipped) "$notice Tap to dismiss." else notice,
                color = if (clipped) Sw.Danger else Sw.TextDim,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).let { m -> if (clipped) m.clickable(onClick = onAcknowledge) else m },
            )
        }
    }
}
