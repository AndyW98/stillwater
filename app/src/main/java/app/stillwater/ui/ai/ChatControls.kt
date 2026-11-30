package app.stillwater.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.theme.Sw

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatIconTooltip(label: String, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        content = content,
    )
}

@Composable
internal fun VideoContextControls(
    attachFrame: Boolean,
    watching: Boolean,
    onAttachFrame: (Boolean) -> Unit,
    onWatching: (Boolean) -> Unit,
) {
    val colors = IconButtonDefaults.filledIconToggleButtonColors(
        containerColor = Sw.Sidebar, contentColor = Sw.TextDim,
        checkedContainerColor = Sw.AccentDeep, checkedContentColor = Sw.Text,
    )
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ChatIconTooltip("Send frame") {
                FilledIconToggleButton(checked = attachFrame, onCheckedChange = onAttachFrame, colors = colors) {
                    Icon(Icons.Rounded.PhotoCamera, "Send frame")
                }
            }
            ChatIconTooltip("Watch together") {
                FilledIconToggleButton(checked = watching, onCheckedChange = onWatching, colors = colors) {
                    Icon(Icons.Rounded.Videocam, "Watch together")
                }
            }
        }
        if (watching) Text("Recent frames are sent with your question.", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun ChatHistoryDialog(vm: ChatViewModel, selectedId: String?, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(vm, query.trim()) { vm.searchChats(query) }
    val chats by results.collectAsStateWithLifecycle(emptyList())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chats") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    query, { query = it }, label = { Text("Search chats") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (chats.isEmpty()) {
                    Text(if (query.isBlank()) "No chats yet." else "No matching chats.", color = Sw.TextDim)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(chats, key = { it.id }) { chat ->
                            TextButton(
                                onClick = { vm.select(chat.id); onDismiss() },
                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Open chat ${chat.title}" },
                            ) {
                                Text(
                                    chat.title, Modifier.fillMaxWidth(), maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (chat.id == selectedId) Sw.Accent else Sw.Text,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.newChat(); onDismiss() }) { Text("New chat") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Sw.Sidebar,
    )
}

@Composable
internal fun EditChatTextDialog(
    title: String,
    initial: String,
    field: String,
    action: String,
    singleLine: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, label = { Text(field) }, singleLine = singleLine,
                maxLines = if (singleLine) 1 else 6, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSubmit(text) }) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Sw.Sidebar,
    )
}
