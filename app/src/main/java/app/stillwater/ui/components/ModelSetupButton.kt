package app.stillwater.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.stillwater.ai.models.ModelState
import app.stillwater.ai.models.progressLabel

/**
 * The set-up button for an on-device model: [label] to start, then the button itself fills with the download
 * and preparation progress ("Downloading 34%"). Tapping while it runs cancels when [onCancel] is given.
 */
@Composable
fun ModelSetupButton(
    state: ModelState,
    onSetUp: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Set up",
    onCancel: (() -> Unit)? = null,
) {
    val progress = when (state) {
        is ModelState.Downloading -> state.progress
        is ModelState.Preparing -> state.progress
        else -> null
    }
    ProgressButton(
        label = label,
        onClick = onSetUp,
        modifier = modifier,
        running = progress != null,
        progress = progress,
        runningLabel = progressLabel(state) ?: label,
        onCancel = onCancel,
    )
}
