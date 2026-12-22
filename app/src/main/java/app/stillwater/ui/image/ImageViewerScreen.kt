package app.stillwater.ui.image

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import app.stillwater.score.LinkedScore
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.midi.ScoreMidiBar
import app.stillwater.ui.midi.ScoreMidiPane
import app.stillwater.ui.openExternally
import app.stillwater.ui.reader.MusicXmlPane
import app.stillwater.ui.reader.PageOverlayLayer
import app.stillwater.ui.reader.PlayAlongBar
import app.stillwater.ui.reader.PlayAlongPrefs
import app.stillwater.ui.reader.ScoreView
import app.stillwater.ui.reader.ScoreViewChooser
import app.stillwater.ui.reader.rememberScoreViews
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shows a photo or other image inside Stillwater (the images half of #7): pinch to zoom, drag to pan when zoomed,
 * double-tap to reset. Tapping a file never hands it to another app; **Open with** stays explicit. A photo of sheet
 * music with a converted MusicXML gets the same play bar and play-along cursor as a PDF (#75): the image is decoded
 * exactly as the conversion decoded it (upright by its EXIF orientation), so the score map lines up.
 */
@Composable
fun ImageViewerScreen(fileId: String, onBack: () -> Unit, onMessage: (String) -> Unit, handleSystemBack: Boolean = true) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(enabled = handleSystemBack, onBack = onBack)
    var title by remember { mutableStateOf("") }
    val image by produceState<Result<Bitmap>?>(null, fileId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = container.localLibrary.get(fileId) ?: error("This file is not available")
                title = file.title
                val (path, uri) = container.localLibrary.mediaFileOrUri(file)
                when {
                    path != null -> app.stillwater.score.ScoreConversions.decodePhoto(path)
                    uri != null -> context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { decodeBounded(it.readBytes()) }
                        ?: error("This image can't be read")
                    else -> error("This file is not available")
                }
            }
        }
    }
    var linkRefresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { linkRefresh++ }
    val linked by produceState<LinkedScore?>(null, fileId, linkRefresh) {
        runCatching { container.playAlongSources.forSource(fileId) }.getOrNull()?.let { value = it }
    }
    val prefs = remember(fileId) { PlayAlongPrefs(context.applicationContext, "image:$fileId") }
    val views = rememberScoreViews(linked, prefs, onMessage)
    val playAlong = views.playAlong
    val barShown by prefs.barShown.collectAsStateWithLifecycle()
    val view = views.view
    val tracking by prefs.tracking.collectAsStateWithLifecycle()
    var showMidi by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Sw.Text)
            if (playAlong != null && !barShown) {
                IconButton(onClick = { prefs.setBarShown(true) }) { Icon(Icons.Rounded.MusicNote, "Play along (MusicXML)") }
            }
            if (linked != null) {
                IconButton(onClick = { playAlong?.session?.silence(); views.closeMidi(); showMidi = true }) { Icon(Icons.Rounded.Piano, "Convert to MIDI") }
            }
            IconButton(onClick = {
                scope.launch {
                    val target = container.sources.source(SourceId.ThisDevice)?.shareTarget(fileId)
                    if (target == null || !openExternally(context, target)) onMessage("No app on this device can open this file")
                }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with another app") }
        }
        if (playAlong != null) ScoreViewChooser(view, views.choose, Modifier.align(Alignment.CenterHorizontally))
        Box(Modifier.weight(1f).fillMaxWidth().background(Sw.Rail).clipToBounds()) {
            val result = image
            when {
                views.midi != null && view == ScoreView.MIDI -> ScoreMidiPane(views.midi)
                playAlong != null && view == ScoreView.MUSICXML -> MusicXmlPane(playAlong)
                result == null -> Unit
                result.isFailure -> Text(result.exceptionOrNull()?.message ?: "This image can't be shown", Modifier.align(Alignment.Center), color = Sw.TextDim)
                else -> ZoomableImage(result.getOrThrow(), title) {
                    if (playAlong != null) PageOverlayLayer(playAlong.overlay(taps = barShown || views.midi != null), page = 0)
                }
            }
        }
        if (views.midi != null) ScoreMidiBar(views.midi, onClose = views.closeMidi)
        else if (playAlong != null && barShown) {
            PlayAlongBar(
                playAlong.session, playAlong.position,
                tracking = tracking, onTracking = prefs::setTracking,
                onChoose = playAlong.choose,
                onPlayPause = { if (!playAlong.session.playPause()) Toast.makeText(context, "Nothing to play here", Toast.LENGTH_SHORT).show() },
                onClose = { playAlong.session.stop(); prefs.setBarShown(false) },
                notice = remember(playAlong) { playAlong.notice() },
            )
        }
    }
    if (showMidi) linked?.let { app.stillwater.ui.midi.MidiExport(it.musicXmlId, onDismiss = { showMidi = false }) }
}

/** [bitmap] fitted to the space, pinch-zoomed (1×–6×) and panned; [over] is drawn over it in the image's own space. */
@Composable
private fun ZoomableImage(bitmap: Bitmap, title: String, over: @Composable () -> Unit) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offsetX by remember(bitmap) { mutableFloatStateOf(0f) }
    var offsetY by remember(bitmap) { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val zoom = rememberTransformableState { _, zoomChange, pan, _ ->
            scale = (scale * zoomChange).coerceIn(1f, 6f)
            val maxX = (scale - 1f) * w / 2f
            val maxY = (scale - 1f) * h / 2f
            offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
            offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
        }
        Box(
            Modifier.fillMaxSize()
                .transformable(zoom, canPan = { scale > 1f })
                .pointerInput(bitmap) { detectTapGestures(onDoubleTap = { scale = 1f; offsetX = 0f; offsetY = 0f }) }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY },
            contentAlignment = Alignment.Center,
        ) {
            val ratio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
            // The image and what's drawn over it share one box, so overlay fractions are image fractions.
            Box(if (ratio >= w / h) Modifier.fillMaxWidth().aspectRatio(ratio) else Modifier.fillMaxSize().aspectRatio(ratio, matchHeightConstraintsFirst = true)) {
                Image(bitmap.asImageBitmap(), contentDescription = title, modifier = Modifier.fillMaxSize())
                over()
            }
        }
    }
}

/** Decodes image bytes no larger than 2000 pixels on the long edge (as photos are read for conversion). */
private fun decodeBounded(bytes: ByteArray): Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
    return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
}
