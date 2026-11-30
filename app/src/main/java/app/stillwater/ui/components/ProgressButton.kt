package app.stillwater.ui.components

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stillwater.ui.theme.Sw

/**
 * The standard button for a long-running action. Idle, it is an ordinary tonal button showing [label]. While
 * [running], its own background fills left to right with [progress] (0..1), or sweeps gently when [progress] is
 * null, and it shows [runningLabel] ("Downloading 34%", "Preparing…"). If [onCancel] is set, tapping the running
 * button cancels; otherwise it is inert while running.
 */
@Composable
fun ProgressButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    running: Boolean = false,
    progress: Float? = null,
    runningLabel: String = label,
    onCancel: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    if (!running) {
        FilledTonalButton(onClick = onClick, modifier = modifier, enabled = enabled, shape = MaterialTheme.shapes.medium) {
            Text(label)
        }
        return
    }
    val shape = MaterialTheme.shapes.medium
    val track = Sw.Elevated
    val fill = Sw.Accent.copy(alpha = 0.45f)
    val reduced = rememberReducedMotion()
    val shown = progress?.coerceIn(0f, 1f)
    val filled by animateFloatAsState(shown ?: 0f, tween(if (reduced) 0 else 250), label = "progress")
    val sweep = if (shown == null && !reduced) {
        rememberInfiniteTransition(label = "sweep").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "sweep",
        ).value
    } else 0f
    Box(
        modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(track)
            .drawBehind {
                if (shown != null) {
                    drawRect(fill, size = Size(size.width * filled, size.height))
                } else if (reduced) {
                    drawRect(fill, size = Size(size.width * 0.35f, size.height)) // a still marker, no motion
                } else {
                    val w = size.width * 0.35f
                    drawRect(fill, Offset(-w + (size.width + w) * sweep, 0f), Size(w, size.height))
                }
            }
            .then(if (onCancel != null) Modifier.clickable(onClickLabel = "Cancel", role = Role.Button, onClick = onCancel) else Modifier)
            .semantics(mergeDescendants = true) {
                stateDescription = runningLabel
                progressBarRangeInfo = shown?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
            }
            .padding(PaddingValues(horizontal = 24.dp, vertical = 10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            runningLabel,
            style = MaterialTheme.typography.labelLarge,
            color = Sw.Text,
            textAlign = TextAlign.Center,
        )
    }
}

/** True when the owner turned system animations off; the sweep then stays still. */
@Composable
internal fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}
