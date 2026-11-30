package app.stillwater.ui.note

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ai.speech.SpeechBackend
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.ui.ai.ChatAction
import app.stillwater.ui.appContainer
import app.stillwater.ui.reader.DownloadAction
import app.stillwater.ui.reader.ReaderFrame
import app.stillwater.ui.reader.VersionPicker
import app.stillwater.ui.theme.Sw
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

private sealed interface Opening {
    data object Pending : Opening
    data object Unavailable : Opening
    data class Found(val target: OpenTarget.Markdown) : Opening
}

/** A Markdown note: rendered, with its versions; this device's notes can be edited into new versions. */
@Composable
fun NoteScreen(
    source: SourceId,
    fileId: String,
    onBack: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onChat: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    handleSystemBack: Boolean = true,
) {
    val container = appContainer()
    val opening by produceState<Opening>(Opening.Pending, source, fileId) {
        value = (container.sources.source(source)?.open(fileId) as? OpenTarget.Markdown)?.let { Opening.Found(it) } ?: Opening.Unavailable
    }
    val actions: @Composable () -> Unit = {
        if (source is SourceId.Peer && onDownload != null) DownloadAction(source, fileId, onDownload)
        onChat?.let { ChatAction(it) }
    }
    when (val o = opening) {
        Opening.Pending -> ReaderFrame("", null, onBack, actions) { Centered { CircularProgressIndicator() } }
        Opening.Unavailable -> ReaderFrame("", null, onBack, actions) { Centered { Text("This note is not available", color = Sw.TextDim) } }
        is Opening.Found -> Note(source, fileId, o.target, onBack, actions, onMessage, handleSystemBack)
    }
}

@Composable
private fun Note(
    source: SourceId, fileId: String, target: OpenTarget.Markdown, onBack: () -> Unit,
    actions: @Composable () -> Unit, onMessage: (String) -> Unit, handleSystemBack: Boolean,
) {
    val container = appContainer()
    val context = LocalContext.current.applicationContext
    val vm: NoteViewModel = viewModel(key = "note-$source-$fileId") {
        NoteViewModel(
            fileId,
            versions = when (source) {
                SourceId.ThisDevice -> container.localVersions.notes
                is SourceId.Peer -> container.peerVersions.notes(source.peerId)
            },
            readOriginal = { readNote(context, container.http, target.uri) },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val versions by vm.versionList.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val editing by vm.editing.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val canEdit by vm.canEdit.collectAsStateWithLifecycle()
    val hasChanges by vm.hasChanges.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val aiEnabled by container.aiSettings.enabled.collectAsStateWithLifecycle()
    val speech by container.aiSettings.speech.collectAsStateWithLifecycle()
    val alwaysWebPictures by container.noteSettings.webPictures.collectAsStateWithLifecycle()
    var webPicturesHere by rememberSaveable(fileId) { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val leaveEditor = { if (hasChanges) confirmDiscard = true else vm.discard() }
    BackHandler(enabled = handleSystemBack && editing, onBack = leaveEditor)

    val topActions: @Composable () -> Unit = {
        if (versions.isNotEmpty() || canEdit) {
            VersionPicker(versions, selected, needsAncestors = false, enabled = !editing, onSelect = vm::select)
        }
        if (editing) {
            TextButton(onClick = leaveEditor, enabled = !saving) { Text("Cancel") }
            TextButton(onClick = { naming = true }, enabled = hasChanges && !saving) { Text("Save version") }
        } else {
            if (canEdit) IconButton(onClick = vm::startEditing) { Icon(Icons.Rounded.Edit, "Edit") }
            val note = (state as? NoteState.Ready)?.text
            if (aiEnabled && speech.output == SpeechBackend.ON_DEVICE && !note.isNullOrBlank()) {
                NoteReadAloud(note, speech.onDeviceVoice, onMessage)
            }
            actions()
            if (target.shareUri != null) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Note options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Open with another app") }, onClick = {
                            menu = false
                            // The version on screen when it's stored here, else the file itself.
                            val versionFile = selected?.let { container.localVersions.notes.file(it) }
                            val uri = versionFile?.let {
                                runCatching { FileProvider.getUriForFile(context, container.fileProviderAuthority, it).toString() }.getOrNull()
                            } ?: target.shareUri
                            openWithAnotherApp(context, uri, target.title, onMessage)
                        })
                    }
                }
            }
        }
    }

    ReaderFrame(target.title, null, onBack, topActions) {
        when (val s = state) {
            NoteState.Loading -> Centered { CircularProgressIndicator() }
            is NoteState.Error -> Centered { Text(s.message, color = Sw.TextDim) }
            is NoteState.Ready -> if (editing) {
                OutlinedTextField(
                    value = draft, onValueChange = vm::updateDraft,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                )
            } else {
                val hosts = remember(s.text) { webPictureHosts(s.text) }
                val showWeb = alwaysWebPictures || webPicturesHere
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (s.truncated) Banner("Showing the start of a large file. Open it in another app to see all of it.")
                    if (hosts.isNotEmpty() && !showWeb) {
                        Banner("Pictures from ${hosts.take(3).joinToString()}${if (hosts.size > 3) " and others" else ""} aren't loaded.") {
                            TextButton(onClick = { webPicturesHere = true }) { Text("Load web pictures") }
                        }
                    }
                    SelectionContainer {
                        Markdown(
                            s.text,
                            imageTransformer = if (showWeb) WebPictures else NoOpImageTransformerImpl(),
                            modifier = Modifier.fillMaxWidth().widthIn(max = 840.dp).padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }

    if (naming) {
        var name by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save version") },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { naming = false; scope.launch { vm.save(name.ifBlank { null }) } }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Back") } },
            containerColor = Sw.Sidebar,
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard your changes?") },
            text = { Text("Your edits haven't been saved as a version.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; vm.discard() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
            containerColor = Sw.Sidebar,
        )
    }
    LaunchedEffect(message) {
        message?.let { onMessage(it); vm.messageShown() }
    }
}

/** Loads http(s) pictures with Coil; anything else (local paths, data: and file: URIs) isn't loaded. */
private object WebPictures : ImageTransformer {
    @Composable
    override fun transform(link: String): ImageData? =
        if (link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true)) {
            Coil3ImageTransformerImpl.transform(link)
        } else null

    @Composable
    override fun intrinsicSize(painter: Painter): Size = Coil3ImageTransformerImpl.intrinsicSize(painter)
}

@Composable
private fun Banner(text: String, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Sw.Card).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, Modifier.weight(1f), color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
        action()
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

/** Lets the owner pick any app that opens Markdown (or text), every time. */
private fun openWithAnotherApp(context: Context, uri: String, title: String, report: (String) -> Unit) {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri.toUri(), "text/markdown")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(view, "Open “$title” with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        report("No app on this device can open this file")
    }
}

/** Reads a note into memory: this device's file or content URI, or a peer's stream (never stored here). */
private suspend fun readNote(context: Context, http: OkHttpClient, uri: String): NoteText = withContext(Dispatchers.IO) {
    val u = uri.toUri()
    when (u.scheme) {
        "file" -> File(requireNotNull(u.path)).inputStream().use { NoteText.read(it) }
        "content" -> (context.contentResolver.openInputStream(u) ?: throw FileNotFoundException(uri)).use { NoteText.read(it) }
        "http", "https" -> http.newCall(Request.Builder().url(uri).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Device responded ${r.code}")
            r.body.byteStream().use { input: InputStream -> NoteText.read(input) }
        }
        else -> throw IOException("Unsupported address")
    }
}
