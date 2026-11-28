package app.stillwater.ui.ai

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ai.agent.AiContext
import app.stillwater.ai.agent.ChatExport
import app.stillwater.ai.agent.ChatSession
import app.stillwater.ai.agent.Decision
import app.stillwater.ai.agent.MessageDetails
import app.stillwater.ai.agent.PendingApproval
import app.stillwater.ai.data.AiChatEntity
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiMessageEntity
import app.stillwater.ai.data.AiRole
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException

@Composable
internal fun ChatAction(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI assistant") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPanel(target: ChatTarget?, expanded: Boolean, onDismiss: () -> Unit) {
    val container = appContainer()
    val vm: ChatViewModel = viewModel {
        ChatViewModel(container.db.ai(), container.aiSettings, container.aiClient, container.aiAgent) { open ->
            if (open == null) "" else {
                val item = container.sources.source(open.source)?.file(open.fileId)?.first()
                val tags = if (open.source == SourceId.ThisDevice) container.localLibrary.tagsFor(open.fileId).first()
                    else emptyList()
                val device = if (open.source == SourceId.ThisDevice) "This device"
                    else container.sources.entries.first().firstOrNull { it.id == open.source }?.name ?: "Another device"
                AiContext.describe(item, tags, device)
            }
        }
    }
    LaunchedEffect(vm) { vm.selectRecent() }

    if (expanded) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Spacer(Modifier.matchParentSize().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss,
                ))
                Surface(
                    modifier = Modifier.align(Alignment.CenterEnd).widthIn(max = 460.dp).fillMaxWidth().fillMaxHeight(),
                    color = Sw.Sidebar, contentColor = Sw.Text,
                ) { ChatContents(vm, target, onDismiss, Modifier.fillMaxSize()) }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Sw.Sidebar,
            contentColor = Sw.Text,
        ) {
            ChatContents(vm, target, onDismiss, Modifier.fillMaxWidth().fillMaxHeight(.92f))
        }
    }
}

@Composable
private fun ChatContents(vm: ChatViewModel, target: ChatTarget?, onDismiss: () -> Unit, modifier: Modifier) {
    val chats by vm.chats.collectAsStateWithLifecycle(emptyList())
    val session by vm.selected.collectAsStateWithLifecycle()
    val connections by vm.connections.collectAsStateWithLifecycle(emptyList())
    var history by remember { mutableStateOf(false) }
    val selected = session
    val chat = chats.firstOrNull { it.id == selected?.chatId }
    val connection = connections.firstOrNull { it.id == chat?.connectionId } ?: connections.firstOrNull { it.isDefault }

    Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AI assistant", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Box {
                TextButton(onClick = { history = true }) { Text("Chats") }
                DropdownMenu(expanded = history, onDismissRequest = { history = false }) {
                    DropdownMenuItem(text = { Text("New chat") }, onClick = { history = false; vm.newChat() })
                    chats.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { history = false; vm.select(entry.id) },
                        )
                    }
                }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close chat") }
        }
        HorizontalDivider(color = Sw.Hairline)
        if (selected != null && chat != null) {
            key(chat.id) { ChatConversation(vm, selected, chat, connections, connection, target, Modifier.weight(1f)) }
        } else {
            TextButton(onClick = { vm.newChat() }) { Text("New chat") }
        }
    }
}

@Composable
private fun ChatConversation(
    vm: ChatViewModel,
    session: ChatSession,
    chat: AiChatEntity,
    connections: List<AiConnectionEntity>,
    connection: AiConnectionEntity?,
    target: ChatTarget?,
    modifier: Modifier,
) {
    val messages by session.messages.collectAsStateWithLifecycle(emptyList())
    val streaming by session.busy.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    val approval by session.pendingApproval.collectAsStateWithLifecycle()
    val error by session.error.collectAsStateWithLifecycle()
    val busy = streaming || preparing == chat.id
    val page = vm.attachmentFor(connection, target?.page)
    var removed by rememberSaveable(chat.id, page?.pageNumber, target?.fileId) { mutableStateOf(false) }
    val attachment = page?.takeUnless { removed }
    var text by rememberSaveable(chat.id) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var instructions by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val list = rememberLazyListState()

    LaunchedEffect(messages.lastOrNull()?.id, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty() && (list.firstVisibleItemIndex >= messages.lastIndex - 2 || messages.size <= 3)) {
            list.scrollToItem(messages.lastIndex)
        }
    }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (connections.isNotEmpty()) {
                    Box {
                        TextButton(enabled = !busy, onClick = { picker = true }) {
                            Text(connection?.name ?: "Choose connection", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                            connections.forEach { choice ->
                                DropdownMenuItem(
                                    text = { Text("${choice.name} · ${choice.model}") },
                                    onClick = { picker = false; vm.setConnection(chat.id, choice.id) },
                                )
                            }
                        }
                    }
                } else {
                    Text("Add a connection in Settings → AI.", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            Box {
                IconButton(enabled = !busy, onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Chat options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Chat instructions") }, onClick = { menu = false; instructions = true })
                    DropdownMenuItem(text = { Text("Export") }, onClick = { menu = false; export = true })
                    DropdownMenuItem(text = { Text("Delete chat") }, onClick = { menu = false; delete = true })
                }
            }
        }
        LazyColumn(
            state = list, modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(messages, key = { it.id }) { ChatMessage(it) }
        }
        approval?.let { ApprovalCard(it, session::resolve) }
        error?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, Modifier.weight(1f), color = Sw.Danger, style = MaterialTheme.typography.bodyMedium)
                if (session.canRetry) TextButton(enabled = !busy, onClick = { session.retry() }) { Text("Retry") }
            }
        }
        attachment?.let {
            InputChip(selected = false, onClick = { removed = true }, enabled = !busy,
                label = { Text("Attached: page ${it.pageNumber}") },
                trailingIcon = { Icon(Icons.Rounded.Close, "Remove attachment", Modifier.size(16.dp)) })
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f), enabled = !busy && connection != null,
                label = { Text("Message") }, maxLines = 4,
            )
            if (busy) {
                TextButton(onClick = { vm.stop(session) }) { Text("Stop") }
            } else {
                Button(enabled = connection != null && (text.isNotBlank() || attachment != null), onClick = {
                    vm.send(session, text, target, attachment) { text = "" }
                }) { Text("Send") }
            }
        }
    }
    if (instructions) ChatInstructions(chat.systemPrompt.orEmpty(), { instructions = false }) {
        vm.setInstructions(chat.id, it)
        instructions = false
    }
    if (export) ChatExportDialog(chat, messages, connection, vm::customInstructions) { export = false }
    if (delete) AlertDialog(
        onDismissRequest = { delete = false },
        title = { Text("Delete this chat?") },
        text = { Text("This removes the conversation from this device.") },
        confirmButton = { TextButton(onClick = { delete = false; vm.deleteChat(session) }) { Text("Delete", color = Sw.Danger) } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } },
        containerColor = Sw.Sidebar,
    )
}

@Composable
private fun ChatMessage(message: AiMessageEntity) {
    val details = MessageDetails.decode(message.toolCallJson)
    when (message.role) {
        AiRole.USER -> Surface(color = Sw.Card, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                if (message.content.isNotBlank()) SelectionContainer { Text(message.content) }
                details.attachedPage?.let { Text("Page $it attached", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall) }
            }
        }
        AiRole.ASSISTANT -> {
            if (message.content.isNotBlank()) {
                val noRemoteImages = remember { NoOpImageTransformerImpl() }
                SelectionContainer { Markdown(message.content, imageTransformer = noRemoteImages) }
            }
            details.toolCalls.forEach {
                Text("Action · ${it.name.replace('_', ' ')}", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        AiRole.TOOL -> SelectionContainer { Text(message.content, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall) }
        AiRole.SYSTEM -> Unit
    }
}

@Composable
private fun ApprovalCard(approval: PendingApproval, onDecision: (Decision) -> Unit) {
    Surface(color = Sw.Card, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(approval.action.description, style = MaterialTheme.typography.titleSmall)
            val args = remember(approval.argumentsJson) {
                runCatching { Json.parseToJsonElement(approval.argumentsJson) as JsonObject }.getOrNull()
            }
            args?.forEach { (name, value) ->
                Text("${name.replace('_', ' ')} · ${(value as? JsonPrimitive)?.content ?: value}", color = Sw.TextDim)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { onDecision(Decision.ALLOW_ONCE) }) { Text("Allow once") }
                TextButton(onClick = { onDecision(Decision.ALWAYS_ALLOW) }) { Text("Always allow") }
                TextButton(onClick = { onDecision(Decision.DENY) }) { Text("Deny") }
            }
        }
    }
}

@Composable
private fun ChatInstructions(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Chat instructions") },
        text = { OutlinedTextField(text, { text = it }, label = { Text("Instructions") }, minLines = 3, maxLines = 8) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Sw.Sidebar,
    )
}

@Composable
private fun ChatExportDialog(
    chat: AiChatEntity,
    messages: List<AiMessageEntity>,
    connection: AiConnectionEntity?,
    customInstructions: () -> String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var include by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val export = {
        ChatExport.toMarkdown(chat, messages, connection?.name, connection?.model, customInstructions().takeIf { include })
    }
    val filename = chat.title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().take(80).ifBlank { "Chat" } + ".md"
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) {
            val markdown = export()
            scope.launch {
                try {
                    val saved = container.aiClient.request {
                        withContext(Dispatchers.IO) {
                            val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException()
                            stream.bufferedWriter().use { it.write(markdown) }
                        }
                    }
                    if (saved != null) onDismiss()
                } catch (_: IOException) {
                    error = "Couldn't save the conversation."
                } catch (_: SecurityException) {
                    error = "Couldn't save the conversation."
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Export conversation") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(include, { include = it })
                    Text("Include custom instructions", Modifier.clickable { include = !include })
                }
                error?.let { Text(it, color = Sw.Danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = { save.launch(filename) }) { Text("Save to…") }
        },
        dismissButton = {
            TextButton(onClick = {
                val markdown = export()
                scope.launch {
                    try {
                        container.aiClient.request {
                            val intent = withContext(Dispatchers.IO) {
                                shareMarkdown(context, container.aiExportAuthority, container.aiExportDirectory, filename, markdown)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                            onDismiss()
                        }
                    } catch (_: IOException) {
                        error = "Couldn't share the conversation."
                    } catch (_: android.content.ActivityNotFoundException) {
                        error = "Couldn't share the conversation."
                    }
                }
            }) { Text("Share") }
        },
        containerColor = Sw.Sidebar,
    )
}

private fun shareMarkdown(context: Context, authority: String, directory: File, name: String, markdown: String): Intent {
    directory.mkdirs()
    val file = File.createTempFile("chat-", ".md", directory).apply { writeText(markdown) }
    val uri = FileProvider.getUriForFile(context, authority, file, name)
    return Intent(Intent.ACTION_SEND).apply {
        type = "text/markdown"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
