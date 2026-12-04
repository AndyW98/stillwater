package app.stillwater.ui.concerts

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stillwater.concerts.ConcertPreflight
import app.stillwater.concerts.DoNotDisturb
import app.stillwater.concerts.PreflightReport
import app.stillwater.concerts.ScoreAvailability
import app.stillwater.concerts.VersionWarning
import app.stillwater.recording.RecordingQuality
import app.stillwater.ui.reader.PageTurnKeys
import app.stillwater.ui.theme.Sw

@Composable
internal fun ConcertCheckButton(ready: Boolean?, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        when (ready) {
            true -> Icon(Icons.Rounded.Check, "Pre-concert check ready", tint = Sw.Online)
            false -> Icon(Icons.Rounded.Warning, "Pre-concert check needs attention", tint = Sw.Danger)
            null -> Icon(Icons.Rounded.Info, "Pre-concert check", tint = Sw.TextDim)
        }
    }
}

internal fun recordingMinutes(text: String): Int? = text.toIntOrNull()?.takeIf { it in 0..1440 }

@Composable
internal fun ConcertPreflightDialog(
    report: PreflightReport?,
    error: Boolean,
    minutesText: String,
    quality: RecordingQuality,
    pedalResponded: Boolean,
    onMinutesChange: (String) -> Unit,
    onPedalResponse: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pre-concert check") },
        containerColor = Sw.Elevated.copy(alpha = 0.94f),
        text = {
            Column(
                Modifier.focusRequester(focus).onPreviewKeyEvent { event ->
                    val turn = PageTurnKeys.actionFor(event.key.nativeKeyCode, swapped = false)
                    if (turn == null || event.nativeKeyEvent.device?.isVirtual != false) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onPedalResponse()
                    // Let the duration field and accessibility controls handle their normal keys.
                    false
                }.focusable().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LaunchedEffect(focus) { focus.requestFocus() }
                when {
                    error -> Text("Couldn't check this concert. Try again.", color = Sw.Danger)
                    report == null -> Text("Checking scores and device…")
                    else -> {
                        CheckScores(report)
                        CheckDevice(report, pedalResponded)
                    }
                }
                val minutes = recordingMinutes(minutesText)
                OutlinedTextField(
                    value = minutesText,
                    onValueChange = { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) onMinutesChange(it) },
                    label = { Text("Recording length (minutes)") },
                    supportingText = { Text(if (minutes == null) "Enter 0–1440 minutes." else "Use 0 if you won’t record.") },
                    isError = minutes == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (report != null && minutes != null && minutes > 0) {
                    val needed = mb(ConcertPreflight.recordingBytes(minutes, quality))
                    val free = report.device.freeBytes?.let(::mb)
                    val storage = if (free == null) "Storage couldn’t be checked" else "$free MB free · About $needed MB needed"
                    CheckItem("Recording storage · ${quality.label}", storage, free == null || report.device.storageShort(minutes, quality))
                }
                Text("Turn off Wi-Fi if you won’t need it during the performance.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = onRefresh) { Text("Check again") } },
    )
}

@Composable
private fun CheckScores(report: PreflightReport) {
    Text("Scores in performance order", style = MaterialTheme.typography.titleSmall)
    if (report.scores.isEmpty()) Text("Add scores to the performance order.")
    if (report.scores.any { !it.readyOffline }) {
        Text(
            "Scores streamed from another device, or a temporary view of one, are not kept and won’t survive losing that device. " +
                "Download them from that device’s library first, one at a time. Nothing is downloaded automatically.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
        )
    }
    for (score in report.scores) {
        val availability = when (score.availability) {
            ScoreAvailability.LOCAL -> "Copy stored on this device · Works without another device"
            ScoreAvailability.LINKED -> "Linked file · Verify it opens offline"
            ScoreAvailability.UNAVAILABLE -> "File unavailable · Check it in your library"
        }
        val version = when (val warning = score.version) {
            is VersionWarning.PeerRequired -> "A recent annotation version needs ${warning.name}."
            VersionWarning.MissingLayer -> "A local version file is missing."
            VersionWarning.UnknownAncestor -> "An annotation version has a missing parent."
            VersionWarning.CheckIncomplete -> "Versions couldn’t be checked."
            null -> null
        }
        CheckItem(score.title, listOfNotNull(availability, version).joinToString("\n"), !score.readyOffline)
    }
}

@Composable
private fun CheckDevice(report: PreflightReport, pedalResponded: Boolean) {
    val device = report.device
    val battery = device.batteryPercent?.let { "$it%" } ?: "Unknown"
    val batteryDetail = when {
        device.lowBattery -> "$battery · Plug in before playing"
        device.pluggedIn -> "$battery · Plugged in"
        else -> battery
    }
    CheckItem("Battery", batteryDetail, device.lowBattery || device.batteryPercent == null)

    val dnd = when (device.doNotDisturb) {
        DoNotDisturb.OFF -> "Off · Turn on in Android Quick Settings"
        DoNotDisturb.PRIORITY -> "On · Priority interruptions may still come through"
        DoNotDisturb.ALARMS -> "On · Alarms allowed"
        DoNotDisturb.TOTAL_SILENCE -> "On · Total silence"
        DoNotDisturb.UNKNOWN -> "Unknown · Check Android Quick Settings"
    }
    CheckItem("Do Not Disturb", dnd, device.doNotDisturb in setOf(DoNotDisturb.OFF, DoNotDisturb.PRIORITY, DoNotDisturb.UNKNOWN))

    val pedal = when {
        pedalResponded -> "Page-turn key received"
        device.keyboardOrPedal -> "Keyboard or pedal detected · Press your pedal to test"
        else -> "No keyboard or pedal detected · Press your pedal to test"
    }
    CheckItem("Page-turn pedal", pedal, !pedalResponded && !device.keyboardOrPedal)
}

@Composable
private fun CheckItem(title: String, detail: String, warning: Boolean) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Sw.Text)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = if (warning) Sw.Danger else Sw.TextDim)
    }
}

private fun mb(bytes: Long) = bytes / 1_000_000
