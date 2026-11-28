package app.stillwater.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.stillwater.backup.BackupWorker
import app.stillwater.backup.DocumentTreeTarget
import app.stillwater.backup.RestorePlan
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.components.formatBytes
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Back up the library to a folder you choose, and restore from one. */
@Composable
fun ColumnScope.BackupSection() {
    val c = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val last by c.backupInfo.last.collectAsStateWithLifecycle()
    val work by remember { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(BackupWorker.UNIQUE) }
        .collectAsStateWithLifecycle(emptyList())
    val info = work.firstOrNull()
    val running = info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED

    var askExport by remember { mutableStateOf(false) }
    var includeFiles by remember { mutableStateOf(true) }
    var filesSize by remember { mutableStateOf<Long?>(null) }
    var restoreTree by remember { mutableStateOf<Uri?>(null) }
    var restorePlan by remember { mutableStateOf<RestorePlan?>(null) }
    var redownload by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(askExport) { if (askExport) filesSize = c.backupExporter.filesSize() }

    fun persist(uri: Uri) = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { persist(uri); BackupWorker.export(context, uri, includeFiles) }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        persist(uri)
        scope.launch {
            try {
                restorePlan = withContext(Dispatchers.IO) { c.planRestore(DocumentTreeTarget.open(context, uri), redownload) }
                restoreTree = uri
            } catch (e: Exception) {
                error = "That folder isn't a Stillwater backup (${e.message ?: "no stillwater-backup.json"})."
            }
        }
    }

    SectionLabel("Backup & restore", Modifier.padding(top = 12.dp))
    SettingsCard {
        Text(
            last?.let { (at, where) -> "Last backup: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))} · $where" }
                ?: "No backup yet",
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "Saves your folders, titles, links, watch progress and devices, and optionally the video files, " +
                "to a folder you choose (e.g. an SD card or a synced cloud folder). Uninstalling Stillwater deletes " +
                "its library, so back up first.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
        )
        if (running) {
            val done = info?.progress?.getInt(BackupWorker.KEY_DONE, 0) ?: 0
            val total = info?.progress?.getInt(BackupWorker.KEY_TOTAL, 0) ?: 0
            val current = info?.progress?.getString(BackupWorker.KEY_CURRENT)
            Text(if (total > 0) "Working… $done of $total" + (current?.let { " · $it" } ?: "") else "Working…", color = Sw.TextDim)
            if (total > 0) LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            info?.outputData?.getString(BackupWorker.KEY_SUMMARY)?.let {
                Text(it, color = if (info.state == WorkInfo.State.FAILED) Sw.Danger else Sw.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            FilledTonalButton(onClick = { askExport = true }, enabled = !running, shape = MaterialTheme.shapes.medium) { Text("Back up now") }
            OutlinedButton(onClick = { restorePicker.launch(null) }, enabled = !running, shape = MaterialTheme.shapes.medium) { Text("Restore…") }
        }
    }

    if (askExport) {
        AlertDialog(
            onDismissRequest = { askExport = false },
            title = { Text("Back up library") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a folder next. A new “Stillwater backup <date>” folder is created inside it.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Include video files", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                (filesSize?.let { formatBytes(it) ?: "0 B" } ?: "…") + " · without them, videos with a link are re-downloaded on restore",
                                style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
                            )
                        }
                        Switch(checked = includeFiles, onCheckedChange = { includeFiles = it })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askExport = false; exportPicker.launch(null) }) { Text("Choose folder") } },
            dismissButton = { TextButton(onClick = { askExport = false }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }

    val plan = restorePlan
    if (plan != null && restoreTree != null) {
        AlertDialog(
            onDismissRequest = { restorePlan = null },
            title = { Text("Restore ${plan.items.size} videos?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("From a backup of “${plan.manifest.device}”, ${DateFormat.getDateInstance().format(Date(plan.manifest.exportedAt))}.")
                    Text("• ${plan.copies} copied from the backup")
                    Text("• ${plan.redownloads} downloaded again from their links")
                    if (plan.relinks > 0) Text("• ${plan.relinks} linked files reconnected")
                    if (plan.skipped.isNotEmpty()) {
                        Text("• ${plan.skipped.size} skipped", color = Sw.TextDim)
                        plan.skipped.groupBy { (it.action as app.stillwater.backup.RestoreAction.Skip).reason }.forEach { (reason, items) ->
                            Text("   ${items.size} × $reason", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Re-download videos without a file", Modifier.weight(1f))
                        Switch(checked = redownload, onCheckedChange = { on ->
                            redownload = on
                            val tree = restoreTree ?: return@Switch
                            scope.launch { restorePlan = withContext(Dispatchers.IO) { c.planRestore(DocumentTreeTarget.open(context, tree), on) } }
                        })
                    }
                    Text("Folders, watch progress and devices are restored too. Nothing already in your library is replaced.",
                        style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    restoreTree?.let { BackupWorker.restore(context, it, redownload) }
                    restorePlan = null
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restorePlan = null }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = { error = null }, title = { Text("Can't restore") }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }, containerColor = Sw.Sidebar,
        )
    }
}
