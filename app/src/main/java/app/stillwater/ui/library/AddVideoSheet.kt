package app.stillwater.ui.library

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.stillwater.data.local.FolderOverview
import app.stillwater.ui.PickedFile
import app.stillwater.ui.theme.Sw

/** One sheet, two entry points (link / files), both feeding the same ingestion pipeline. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddVideoSheet(
    folders: FolderOverview?,
    initialFolderId: Long?,
    onDismiss: () -> Unit,
    onAddLink: (url: String, folderId: Long?) -> Unit,
    onAddFiles: (files: List<PickedFile>, keepInPlace: Boolean, folderId: Long?) -> Unit,
) {
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf("") }
    var keepInPlace by rememberSaveable { mutableStateOf(false) }
    var folderId by rememberSaveable { mutableStateOf(initialFolderId) }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        // Persist the read grant: ingestion runs in a background worker, and references need it forever.
        val picked = uris.map { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            PickedFile(uri.toString(), displayName(context, uri))
        }
        askNotificationsOnce()
        onAddFiles(picked, keepInPlace, folderId)
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Sw.Sidebar) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add to this device", style = MaterialTheme.typography.titleLarge)

            FolderPicker(folders, folderId) { folderId = it }

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Video link") },
                placeholder = { Text("https://…") },
                leadingIcon = { Icon(Icons.Rounded.Link, null) },
                trailingIcon = {
                    IconButton(onClick = { clipboardText(context)?.let { url = it.trim() } }) {
                        Icon(Icons.Rounded.ContentPaste, "Paste")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (url.isNotBlank()) { askNotificationsOnce(); onAddLink(url.trim(), folderId); onDismiss() }
                }),
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Sw.Content, focusedContainerColor = Sw.Content),
            )
            Text(
                "Direct video links, or pages that publish their video openly. The video is downloaded into this device's library.",
                style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
            )
            Button(
                onClick = { askNotificationsOnce(); onAddLink(url.trim(), folderId); onDismiss() },
                enabled = url.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) { Text("Add link") }

            Row(verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f), color = Sw.Hairline)
                Text("or", color = Sw.TextMuted, modifier = Modifier.padding(horizontal = 12.dp))
                HorizontalDivider(Modifier.weight(1f), color = Sw.Hairline)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep files where they are", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (keepInPlace) "Only indexed; the original file stays put" else "Files are copied into the library",
                        style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
                    )
                }
                Switch(checked = keepInPlace, onCheckedChange = { keepInPlace = it })
            }
            FilledTonalButton(
                onClick = { picker.launch(arrayOf("video/*")) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Rounded.FolderOpen, null)
                Spacer(Modifier.width(8.dp))
                Text("Choose files")
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
fun FolderPicker(folders: FolderOverview?, selected: Long?, onSelect: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = folders?.folders?.firstOrNull { it.id == selected }?.name ?: "Unsorted"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Folder", color = Sw.TextDim, modifier = Modifier.padding(end = 8.dp))
        Column {
            TextButton(onClick = { open = true }) { Text(name) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("Unsorted") }, onClick = { onSelect(null); open = false })
                folders?.folders?.forEach { f ->
                    DropdownMenuItem(text = { Text(f.name) }, onClick = { onSelect(f.id); open = false })
                }
            }
        }
    }
}

private fun clipboardText(context: Context): String? {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
