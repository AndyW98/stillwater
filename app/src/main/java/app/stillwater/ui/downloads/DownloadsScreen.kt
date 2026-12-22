package app.stillwater.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalFile
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.EmptyState
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.components.formatBytes
import app.stillwater.ui.theme.Sw
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** Human-readable state of one queue item. */
fun queueStatusText(v: LocalFile, wifiOnly: Boolean = false): String = when (v.status) {
    IngestStatus.PENDING -> if (wifiOnly && v.sourceUrl != null) "Queued · waits for Wi-Fi" else "Queued"
    IngestStatus.ACQUIRING -> v.progress?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Downloading…"
    IngestStatus.PROBING -> "Reading metadata…"
    IngestStatus.PAUSED -> v.progress?.let { "Paused at ${(it * 100).toInt()}%" } ?: "Paused"
    IngestStatus.FAILED -> "Failed: ${v.error ?: "unknown error"}"
    IngestStatus.READY -> "Done"
}

/** The two areas of the background-activity screen (#122). */
enum class ActivityTab(val title: String) { DOWNLOADS("Downloads"), CONVERSIONS("Conversions") }

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit = {},
    initialTab: ActivityTab = ActivityTab.DOWNLOADS,
    extraContent: @Composable () -> Unit = {},
) {
    val c = appContainer()
    val items by remember { c.localLibrary.downloads() }.collectAsStateWithLifecycle(emptyList())
    val prefs by c.downloadSettings.value.collectAsStateWithLifecycle()
    val jobs by remember { c.conversions.jobs() }.collectAsStateWithLifecycle(emptyList())
    val batches by remember { c.conversions.batches() }.collectAsStateWithLifecycle(emptyList())
    val conversions = remember(jobs, batches) { ConversionBatchView.group(batches, jobs) }
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val scope = rememberCoroutineScope()
    val failed = items.count { it.status == IngestStatus.FAILED }
    val (active, rest) = items.partition { it.status == IngestStatus.ACQUIRING || it.status == IngestStatus.PROBING }
    val converting = jobs.count { !it.state.finished }
    val actions = remember(c) {
        ConversionActions(
            cancel = { id -> scope.launch { c.conversions.cancel(id) } },
            cancelBatch = { id -> scope.launch { c.conversions.cancelBatch(id) } },
            retry = { id, approve -> scope.launch { c.conversions.retry(id, approve) } },
            open = onOpenFile,
            clearFinished = { scope.launch { c.conversions.clearFinished() } },
            retryBatch = { id, approve -> scope.launch { c.conversions.retryBatch(id, approve) } },
        )
    }

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text("Downloads", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (tab == ActivityTab.DOWNLOADS) {
                        "${active.size} active · up to ${prefs.maxConcurrent} at a time" + if (prefs.wifiOnly) " · Wi-Fi only" else ""
                    } else {
                        "$converting unfinished · one at a time"
                    },
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
                )
            }
            if (tab == ActivityTab.DOWNLOADS && failed > 0) {
                TextButton(onClick = { scope.launch { c.localLibrary.retryAllFailed() } }) { Text("Retry failed") }
                TextButton(onClick = { scope.launch { c.localLibrary.clearFailed() } }) { Text("Clear failed", color = Sw.Danger) }
            }
        }
        PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent, contentColor = Sw.Accent) {
            ActivityTab.entries.forEach { t ->
                val count = if (t == ActivityTab.DOWNLOADS) items.size else converting
                Tab(
                    selected = t == tab, onClick = { tab = t },
                    text = { Text(if (count > 0) "${t.title} ($count)" else t.title, maxLines = 1) },
                    selectedContentColor = Sw.Accent, unselectedContentColor = Sw.TextDim,
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (tab == ActivityTab.CONVERSIONS) {
                conversionsSection(conversions, actions)
                return@LazyColumn
            }
            item { extraContent() }
            if (items.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Rounded.Download, "Nothing downloading",
                        "Links you add and files you download from other devices show up here while they're on their way.",
                        modifier = Modifier.height(360.dp),
                    )
                }
            }
            if (active.isNotEmpty()) item { SectionLabel("In progress", Modifier.widthIn(max = 860.dp).fillMaxWidth()) }
            items(active, key = { it.id }) { v -> QueueRow(v, prefs.wifiOnly) }
            if (rest.isNotEmpty()) item { SectionLabel("Queued, paused & failed", Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(top = 8.dp)) }
            items(rest, key = { it.id }) { v -> QueueRow(v, prefs.wifiOnly) }
        }
    }
}

@Composable
private fun QueueRow(v: LocalFile, wifiOnly: Boolean) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    Surface(
        color = Sw.Card, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(96.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(Sw.CardHigh),
                contentAlignment = Alignment.Center,
            ) {
                val thumb = c.localLibrary.thumbnailFile(v)
                if (thumb != null) AsyncImage(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Rounded.Movie, null, tint = Sw.TextMuted)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(v.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(queueStatusText(v, wifiOnly), formatBytes(v.sizeBytes)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (v.status == IngestStatus.FAILED) Sw.Danger else Sw.TextMuted,
                )
                if (v.status == IngestStatus.ACQUIRING || v.status == IngestStatus.PAUSED) {
                    val p = v.progress
                    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    else if (v.status == IngestStatus.ACQUIRING) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            when (v.status) {
                IngestStatus.PENDING, IngestStatus.ACQUIRING, IngestStatus.PROBING ->
                    IconButton(onClick = { scope.launch { c.localLibrary.pause(v.id) } }) { Icon(Icons.Rounded.Pause, "Pause") }
                IngestStatus.PAUSED ->
                    IconButton(onClick = { scope.launch { c.localLibrary.resume(v.id) } }) { Icon(Icons.Rounded.PlayArrow, "Resume") }
                IngestStatus.FAILED ->
                    IconButton(onClick = { scope.launch { c.localLibrary.retry(v.id) } }) { Icon(Icons.Rounded.Refresh, "Retry") }
                IngestStatus.READY -> Unit
            }
            IconButton(onClick = { scope.launch { c.localLibrary.deleteVideo(v.id) } }) {
                Icon(Icons.Rounded.Close, "Cancel and remove", tint = Sw.TextMuted)
            }
        }
    }
}
