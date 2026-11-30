package app.stillwater.ui.player

import android.app.Activity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import app.stillwater.core.model.IngestStatus
import app.stillwater.source.SourceId
import app.stillwater.source.FileDetail
import app.stillwater.ui.ai.ChatAction
import app.stillwater.ui.ai.VideoAttachment
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.formatBytes
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.library.FolderPicker
import app.stillwater.ui.shell.NameDialog
import app.stillwater.ui.theme.Sw
import java.text.DateFormat
import java.util.Date

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    source: SourceId,
    videoId: String,
    wide: Boolean,
    onBack: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    /** Opens the next video in the list; null when this is the last one. */
    onPlayNext: (() -> Unit)? = null,
    /** Told about the item as it changes, so one that turns out not to be a video can move on. */
    onItemChanged: (app.stillwater.source.FileCard) -> Unit = {},
    onChat: ((VideoAttachment?) -> Unit)? = null,
    onVideoAttachment: ((VideoAttachment) -> Unit)? = null,
) {
    val container = appContainer()
    val context = LocalContext.current
    val vm: PlayerViewModel = viewModel(key = "player-$source-$videoId") {
        PlayerViewModel(container, context.applicationContext, source, videoId)
    }
    val detail by vm.detail.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val closed by vm.closed.collectAsStateWithLifecycle()
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val videoView = remember { arrayOfNulls<PlayerView>(1) }
    val attachment = remember(vm) {
        VideoAttachment(playing = { vm.player.isPlaying }) { videoView[0]?.captureAiFrame() }
    }
    LaunchedEffect(attachment, onVideoAttachment != null) { onVideoAttachment?.invoke(attachment) }

    LaunchedEffect(closed) { if (closed) onBack() }
    val card = detail?.card
    LaunchedEffect(card?.status, card?.kind) { card?.let(onItemChanged) }

    // Autoplay the next video from the list this one was opened from.
    val playerPrefs by container.playerPrefs.value.collectAsStateWithLifecycle()
    LaunchedEffect(vm, onPlayNext) {
        vm.ended.collect { if (playerPrefs.autoplayNext) onPlayNext?.invoke() }
    }

    // Picture-in-picture: the activity enters it on leave while a video plays.
    val pip = LocalPip.current
    val isPlaying by vm.isPlaying.collectAsStateWithLifecycle()
    DisposableEffect(isPlaying, playerPrefs.pictureInPicture) {
        pip.wantsPip = isPlaying && playerPrefs.pictureInPicture
        onDispose { pip.wantsPip = false }
    }
    var seekHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(seekHint) { if (seekHint != null) { kotlinx.coroutines.delay(700); seekHint = null } }
    LaunchedEffect(vm) { vm.messages.collect { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() } }

    // Pause when the app goes to the background; keep position across rotation (player lives in the VM).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.player.pause() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // Immersive fullscreen.
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(fullscreen) {
        onFullscreenChange(fullscreen)
        val window = activity?.window
        if (window != null) {
            val ctl = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctl.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                ctl.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {}
    }
    DisposableEffect(Unit) {
        onDispose {
            onFullscreenChange(false)
            if (activity?.isChangingConfigurations != true) vm.player.pause()
            activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars()) }
        }
    }

    val playerView: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.background(Color.Black), contentAlignment = Alignment.Center) {
            val d = detail
            if (d != null && d.card.status != IngestStatus.READY) {
                IngestStatusBox(d, canRetry = !vm.readOnly, onRetry = vm::retryIngest)
            } else {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            videoView[0] = this
                            player = vm.player
                            setShowNextButton(false)
                            setShowPreviousButton(false)
                            setShowSubtitleButton(true)
                            setFullscreenButtonClickListener { fullscreen = it }
                            // Double-tap left/right half to skip; single tap toggles the controls.
                            // Taps on the controls themselves are handled by the buttons first.
                            val view = this
                            val detector = android.view.GestureDetector(ctx, object : android.view.GestureDetector.SimpleOnGestureListener() {
                                override fun onDown(e: android.view.MotionEvent) = true
                                override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                                    if (view.isControllerFullyVisible) view.hideController() else view.showController()
                                    return true
                                }
                                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                                    val secs = container.playerPrefs.value.value.seekSeconds
                                    val forward = e.x > view.width / 2f
                                    vm.seekBy(if (forward) secs * 1000L else -secs * 1000L)
                                    seekHint = if (forward) "+$secs s" else "−$secs s"
                                    return true
                                }
                            })
                            setOnTouchListener { v, ev -> detector.onTouchEvent(ev).also { if (ev.action == android.view.MotionEvent.ACTION_UP) v.performClick() } }
                        }
                    },
                    onRelease = {
                        if (videoView[0] === it) videoView[0] = null
                        it.player = null
                    },
                    update = {
                        it.setFullscreenButtonState(fullscreen)
                        it.useController = !pip.inPip
                        it.keepScreenOn = isPlaying
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                seekHint?.let { hint ->
                    Text(
                        hint, color = Color.White, style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.background(Color(0x99000000), MaterialTheme.shapes.large).padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
                error?.let { msg ->
                    Column(Modifier.background(Color(0xCC000000)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.ErrorOutline, null, tint = Sw.Danger)
                        Text(msg, color = Sw.Text, modifier = Modifier.padding(vertical = 8.dp))
                        TextButton(onClick = vm::retryPlayback) { Text("Try again") }
                    }
                }
            }
        }
    }

    if (fullscreen) {
        playerView(Modifier.fillMaxSize())
        androidx.activity.compose.BackHandler { fullscreen = false }
        return
    }

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(
                detail?.card?.title ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            onChat?.let { open ->
                ChatAction { open(attachment.takeIf { videoView[0] != null }) }
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 24.dp else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shape = if (wide) MaterialTheme.shapes.large else androidx.compose.ui.graphics.RectangleShape
            Surface(shape = shape, color = Color.Black, modifier = Modifier.widthIn(max = 1100.dp).fillMaxWidth()) {
                playerView(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            }
            detail?.let { d ->
                DetailsPanel(d, vm, Modifier.widthIn(max = 1100.dp).fillMaxWidth().padding(16.dp))
            }
        }
    }
}

@Composable
private fun IngestStatusBox(d: FileDetail, canRetry: Boolean, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        if (d.card.status == IngestStatus.FAILED) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = Sw.Danger, modifier = Modifier.size(36.dp))
            Text("Couldn't add this video", style = MaterialTheme.typography.titleMedium, color = Sw.Text, modifier = Modifier.padding(top = 8.dp))
            Text(d.card.error ?: "", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
            if (canRetry) Button(onClick = onRetry) { Text("Retry") }
        } else if (d.card.status == IngestStatus.PAUSED) {
            Text("Download paused", style = MaterialTheme.typography.titleMedium, color = Sw.Text)
            Text("Resume it from the Downloads screen.", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        } else {
            CircularProgressIndicator()
            Text(
                d.card.progress?.let { "Adding… ${(it * 100).toInt()}%" } ?: "Adding…",
                color = Sw.TextDim, modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsPanel(d: FileDetail, vm: PlayerViewModel, modifier: Modifier) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    var editingTags by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(d.card.title, style = MaterialTheme.typography.headlineSmall)
        val meta = listOfNotNull(
            formatDuration(d.card.durationMs),
            if (d.width != null && d.height != null && d.width > 0) "${d.width}×${d.height}" else null,
            formatBytes(d.card.sizeBytes),
            if (vm.readOnly) null else (d.folderName ?: "Unsorted"),
            if (d.isReference) "Linked file" else null,
        )
        if (meta.isNotEmpty()) Text(meta.joinToString("  ·  "), color = Sw.TextDim, style = MaterialTheme.typography.bodyMedium)
        if (tags.isNotEmpty()) Text(tags.joinToString("  ") { "#$it" }, color = Sw.Accent, style = MaterialTheme.typography.bodyMedium)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                if (d.card.watched) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                if (d.card.watched) "Mark unwatched" else "Mark watched",
            ) { vm.toggleWatched() }
            if (vm.readOnly) {
                DownloadAction(vm)
            } else {
                // Local items: organize / maintain. Never a "download" action.
                Box {
                    ActionButton(Icons.Rounded.DriveFileMove, "Move") { moving = true }
                    if (moving) {
                        DropdownMenu(expanded = true, onDismissRequest = { moving = false }) {
                            DropdownMenuItem(text = { Text("Unsorted") }, onClick = { vm.moveTo(null); moving = false })
                            folders?.folders?.forEach { f ->
                                DropdownMenuItem(text = { Text(f.name) }, onClick = { vm.moveTo(f.id); moving = false })
                            }
                        }
                    }
                }
                ActionButton(
                    if (d.card.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    if (d.card.favorite) "Favourite" else "Add to favourites",
                ) { vm.toggleFavorite() }
                ActionButton(Icons.Rounded.Tag, "Tags") { editingTags = true }
                ActionButton(Icons.Rounded.Edit, "Rename") { renaming = true }
                if (d.card.status == IngestStatus.READY) ActionButton(Icons.Rounded.Refresh, "Re-index") { vm.reindex() }
                if (d.card.status == IngestStatus.READY) app.stillwater.ui.isolation.IsolatePartEntry(d.card.id)
                if (d.card.status == IngestStatus.READY) app.stillwater.ui.transcription.TranscribeEntry(d.card.id)
                ActionButton(Icons.Rounded.Delete, "Delete", danger = true) { confirmDelete = true }
            }
        }
        if (!vm.readOnly) app.stillwater.ui.isolation.IsolatePartProgress(d.card.id)
        if (!vm.readOnly) app.stillwater.ui.transcription.TranscribeProgress(d.card.id)

        Surface(color = Sw.Card, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val fromPeer = vm.peerNameFor(d.sourceUrl)
                InfoRow(
                    "Source",
                    when {
                        vm.readOnly -> "Streaming from peer (not stored on this device)"
                        fromPeer != null -> "Downloaded from $fromPeer"
                        d.sourceUrl != null -> "Added from link"
                        else -> "Added from file"
                    },
                )
                if (fromPeer == null) d.sourceUrl?.let { url -> InfoRow("Link", url, selectable = true) }
                d.addedAt?.let { InfoRow("Added", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))) }
                d.mimeType?.let { InfoRow("Format", it) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${d.card.title}\"?") },
            text = {
                Text(
                    if (d.isReference) "It's removed from the library. The original file is left untouched."
                    else "The video file is removed from this device.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text("Delete", color = Sw.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = Sw.Sidebar,
        )
    }
    if (editingTags) TagsDialog(allTags, tags, onDismiss = { editingTags = false }) { vm.setTags(it); editingTags = false }
    if (renaming) NameDialog("Rename video", d.card.title, "Save", { renaming = false }) { vm.rename(it); renaming = false }
}

/** Remote items only: an explicit per-video copy. Streaming stays the default. */
@Composable
private fun DownloadAction(vm: PlayerViewModel) {
    val copy by vm.localCopy.collectAsStateWithLifecycle()
    val c = copy
    when {
        c == null || c.status == IngestStatus.FAILED ->
            ActionButton(Icons.Rounded.Download, if (c == null) "Download to this device" else "Retry download") {
                if (c == null) vm.download() else vm.retryDownload(c.id)
            }
        c.status == IngestStatus.READY -> ActionButton(Icons.Rounded.DownloadDone, "On this device") {}
        else -> ActionButton(
            Icons.Rounded.Downloading,
            c.progress?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Downloading…",
        ) {}
    }
}

@Composable
fun ActionButton(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
            containerColor = Sw.Card, contentColor = if (danger) Sw.Danger else Sw.Text,
        ),
    ) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

@Composable
private fun InfoRow(label: String, value: String, selectable: Boolean = false) {
    Row {
        Text(label, color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.widthIn(min = 72.dp))
        if (selectable) SelectionContainer { Text(value, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim) }
        else Text(value, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
    }
}
