package app.stillwater.ui.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.downloads.DownloadPrefs
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw

@Composable
fun ColumnScope.DownloadsSection(extra: @Composable ColumnScope.() -> Unit = {}) {
    val settings = appContainer().downloadSettings
    val prefs by settings.value.collectAsStateWithLifecycle()

    SectionLabel("Downloads", Modifier.padding(top = 12.dp))
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("Simultaneous downloads", style = MaterialTheme.typography.titleSmall)
                Text("Others wait in the queue.", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
            }
            SingleChoiceSegmentedButtonRow {
                val range = DownloadPrefs.CONCURRENCY_RANGE.toList()
                range.forEachIndexed { i, n ->
                    SegmentedButton(
                        selected = prefs.maxConcurrent == n,
                        onClick = { settings.update { it.copy(maxConcurrent = n) } },
                        shape = SegmentedButtonDefaults.itemShape(i, range.size),
                    ) { Text("$n") }
                }
            }
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        ToggleRow("Wi-Fi only", "Downloads from links wait for Wi-Fi. Applies to newly queued items.", prefs.wifiOnly) { on ->
            settings.update { it.copy(wifiOnly = on) }
            runCatching { app.stillwater.subscriptions.SubscriptionWorker.schedule(context, on) }
        }
        ToggleRow(
            "Download subtitles",
            "Save captions in ${app.stillwater.extract.SubtitleFiles.preferredLanguages().joinToString(" and ") { app.stillwater.extract.SubtitleFiles.label(it) }} when a site offers them.",
            prefs.subtitles,
        ) { on -> settings.update { it.copy(subtitles = on) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("Default quality", style = MaterialTheme.typography.bodyLarge)
                Text("Pre-selected when you add a link.", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
            }
            var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            androidx.compose.foundation.layout.Box {
                androidx.compose.material3.TextButton(onClick = { open = true }) { Text(prefs.defaultQuality.label) }
                androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    app.stillwater.extract.Quality.entries.forEach { q ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(q.label) }, onClick = { settings.update { it.copy(defaultQuality = q) }; open = false })
                    }
                }
            }
        }
        extra()
    }
}
