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
        extra()
    }
}
