package app.stillwater.ui.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.launch

/** Version and self-update for the yt-dlp link downloader. */
@Composable
fun ColumnScope.LinkDownloaderSection() {
    val container = appContainer()
    val extractor = container.linkExtractor
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var lastCheck by remember { mutableStateOf(container.ytDlp.lastUpdateCheck()) }

    LaunchedEffect(extractor) { version = extractor.version() }

    SectionLabel("Link downloader", Modifier.padding(top = 12.dp))
    SettingsCard {
        Text("yt-dlp", style = MaterialTheme.typography.titleSmall)
        Text(
            version?.let { "Version $it" } ?: "Starting up…",
            style = MaterialTheme.typography.bodyMedium, color = Sw.TextDim,
        )
        Text(
            "Reads pasted links from video sites. Sites change often, so it updates itself once a day " +
                "on Wi-Fi from the yt-dlp project on GitHub. " +
                (lastCheck?.let { "Last checked " + android.text.format.DateUtils.getRelativeTimeSpanString(it) + "." } ?: "Not checked yet."),
            style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            FilledTonalButton(
                enabled = !busy,
                shape = MaterialTheme.shapes.medium,
                onClick = {
                    busy = true
                    status = null
                    scope.launch {
                        status = try {
                            if (extractor.update()) "Updated" else "Already up to date"
                        } catch (e: Exception) {
                            "Update failed: ${e.message ?: "unknown error"}"
                        }
                        version = extractor.version()
                        lastCheck = container.ytDlp.lastUpdateCheck()
                        busy = false
                    }
                },
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.SystemUpdateAlt, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "Updating…" else "Update yt-dlp")
            }
            status?.let { Text(it, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp)) }
        }
    }
}
