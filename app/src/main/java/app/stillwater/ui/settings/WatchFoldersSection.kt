package app.stillwater.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.library.FolderPicker
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.launch

@Composable
fun ColumnScope.WatchFoldersSection() {
    val c = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val watched by c.watchFolders.folders.collectAsStateWithLifecycle(emptyList())
    val overview by c.localLibrary.folderOverview().collectAsStateWithLifecycle(null)
    var picked by remember { mutableStateOf<Uri?>(null) }
    var target by remember { mutableStateOf<Long?>(null) }
    var copy by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            picked = uri
        }
    }

    SectionLabel("Watched folders", Modifier.padding(top = 12.dp))
    SettingsCard {
        Text(
            "Videos and PDFs that appear in these folders (e.g. your camera folder) are added to the library automatically.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
        )
        watched.forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.FolderSpecial, null, tint = Sw.Accent)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(w.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (w.copy) "Copied" else "Linked") + " into " +
                            (overview?.folders?.firstOrNull { it.id == w.targetFolderId }?.name ?: "Unsorted"),
                        style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
                    )
                }
                IconButton(onClick = { scope.launch { status = "${w.name}: ${c.watchFolders.scan(w)} new" } }) { Icon(Icons.Rounded.Refresh, "Scan now") }
                IconButton(onClick = { scope.launch { c.watchFolders.remove(w.id) } }) { Icon(Icons.Rounded.RemoveCircleOutline, "Stop watching", tint = Sw.TextMuted) }
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim) }
        FilledTonalButton(onClick = { picker.launch(null) }, shape = MaterialTheme.shapes.medium) { Text("Watch a folder…") }
    }

    picked?.let { uri ->
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("Watch “${DocumentFile.fromTreeUri(context, uri)?.name ?: "folder"}”") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FolderPicker(overview, target) { target = it }
                    ToggleRow("Copy into the library", "Off: videos stay in that folder and are only linked.", copy) { copy = it }
                    ToggleRow("Add videos already there", "Off: only videos added from now on.", existing) { existing = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = DocumentFile.fromTreeUri(context, uri)?.name ?: "Folder"
                    scope.launch {
                        val n = c.watchFolders.add(uri.toString(), name, target, copy, existing)
                        status = if (existing) "Watching $name · adding $n videos" else "Watching $name"
                    }
                    picked = null
                }) { Text("Watch") }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }
}
