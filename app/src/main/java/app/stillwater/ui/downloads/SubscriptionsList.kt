package app.stillwater.ui.downloads

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.subscriptions.SubscriptionEntity
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Followed playlists/channels, shown at the top of the Downloads screen. */
@Composable
fun SubscriptionsList() {
    val c = appContainer()
    val subs by c.subscriptions.subscriptions.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    if (subs.isEmpty()) return

    Column(Modifier.widthIn(max = 860.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Subscriptions", Modifier.weight(1f))
            TextButton(onClick = { scope.launch { status = "Checking…"; status = "Found ${c.subscriptions.checkAll()} new" } }) { Text("Check all now") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim, modifier = Modifier.padding(horizontal = 12.dp)) }
        subs.forEach { s ->
            Surface(color = Sw.Card, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.RssFeed, null, tint = Sw.Accent)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(s.title ?: s.url, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            s.lastError?.let { "Last check failed: $it" }
                                ?: s.lastCheckedAt?.let { "Checked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))}" }
                                ?: "Not checked yet",
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (s.lastError != null) Sw.Danger else Sw.TextMuted,
                        )
                    }
                    IconButton(onClick = { scope.launch { val r = c.subscriptions.check(s); status = r.error ?: "${s.title ?: "Subscription"}: ${r.added} new" } }) {
                        Icon(Icons.Rounded.Refresh, "Check now")
                    }
                    IconButton(onClick = { removing = s }) { Icon(Icons.Rounded.RemoveCircleOutline, "Unsubscribe", tint = Sw.TextMuted) }
                }
            }
        }
    }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Unsubscribe from ${s.title ?: "this playlist"}?") },
            text = { Text("No new videos will be added. Videos already downloaded stay in your library.") },
            confirmButton = { TextButton(onClick = { scope.launch { c.subscriptions.unsubscribe(s.id) }; removing = null }) { Text("Unsubscribe", color = Sw.Danger) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }
}
