package app.stillwater.ui.ai

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stillwater.ui.components.rememberReducedMotion
import app.stillwater.ui.theme.Sw
import kotlin.math.PI
import kotlin.math.sin

/** Who the waveform shows: the owner talking, the assistant talking, or neither (transcribing or thinking). */
enum class WaveMode(val description: String) {
    LISTENING("Listening"),
    SPEAKING("Speaking"),
    WAITING("Thinking"),
}

internal const val WAVE_BARS = 7
private val PROFILE = floatArrayOf(0.5f, 0.75f, 0.92f, 1f, 0.92f, 0.75f, 0.5f)

/**
 * Bar heights (0..1) for [mode] at [level] (0..1) and animation time [phase] (0..1, one cycle). Listening and
 * speaking follow the level, with a small per-bar ripple so a steady sound still looks alive; waiting is a calm
 * slow wave. With [reducedMotion] the bars only follow the level (no ripple), and waiting is still.
 */
internal fun waveformBars(mode: WaveMode, level: Float, phase: Float, reducedMotion: Boolean): List<Float> {
    val shown = level.coerceIn(0f, 1f)
    return List(WAVE_BARS) { index ->
        val wave = if (reducedMotion) 0f else sin(2 * PI * (phase + index / WAVE_BARS.toFloat())).toFloat()
        when (mode) {
            WaveMode.WAITING -> if (reducedMotion) 0.25f else 0.25f + 0.1f * wave
            WaveMode.LISTENING, WaveMode.SPEAKING -> {
                val idle = 0.12f + if (shown < 0.05f) 0.04f * wave else 0f
                (idle + shown * PROFILE[index] * (0.85f + 0.15f * wave)).coerceIn(0.08f, 1f)
            }
        }
    }
}

/**
 * A small row of bars that moves with the voice: the microphone while [WaveMode.LISTENING], the reply while
 * [WaveMode.SPEAKING], a calm idle wave while [WaveMode.WAITING]. Colours come from `Sw`; system animations off
 * turns the ripple and idle motion off. Screen readers hear "Listening", "Speaking" or "Thinking".
 */
@Composable
fun VoiceWaveform(mode: WaveMode, level: Float, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val smoothed by animateFloatAsState(level, tween(if (reduced) 0 else 90), label = "level")
    val phase = if (reduced) 0f else {
        val period = if (mode == WaveMode.WAITING) 2_400 else 900
        rememberInfiniteTransition(label = "wave").animateFloat(
            0f, 1f, infiniteRepeatable(tween(period, easing = LinearEasing), RepeatMode.Restart), label = "phase",
        ).value
    }
    val color = when (mode) {
        WaveMode.LISTENING -> Sw.Accent
        WaveMode.SPEAKING -> Sw.Text
        WaveMode.WAITING -> Sw.TextMuted
    }
    val bars = waveformBars(mode, smoothed, phase, reduced)
    Canvas(modifier.size(width = 56.dp, height = 28.dp).semantics { contentDescription = mode.description }) {
        val gap = size.width / (WAVE_BARS * 2 - 1)
        bars.forEachIndexed { index, height ->
            val barHeight = size.height * height
            drawRoundRect(
                color,
                topLeft = Offset(index * gap * 2, (size.height - barHeight) / 2),
                size = Size(gap, barHeight),
                cornerRadius = CornerRadius(gap / 2),
            )
        }
    }
}
