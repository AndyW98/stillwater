package app.stillwater.ui.midi

import android.content.Context
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.AppContainer
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.conversions.ConversionKind
import app.stillwater.conversions.ConversionState
import app.stillwater.midi.ScoreToMidiException
import app.stillwater.source.OpenTarget
import app.stillwater.ui.ShareFiles
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.openExternally
import app.stillwater.ui.suggestedFileName
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where an export the person asked for has got to. */
internal sealed interface MidiExportState {
    data object Working : MidiExportState
    data class Ready(val fileId: String, val measures: Int, val warnings: List<String>) : MidiExportState
    data class Failed(val message: String) : MidiExportState
}

/** [error] is why the export couldn't be queued; [job] is null until the queue has it. */
internal fun midiExportState(error: String?, job: ConversionJobEntity?): MidiExportState = when {
    error != null -> MidiExportState.Failed(error)
    job == null -> MidiExportState.Working
    job.state == ConversionState.COMPLETED && job.resultFileId != null ->
        MidiExportState.Ready(job.resultFileId, job.measures, job.warnings?.lines().orEmpty())
    job.state.finished -> MidiExportState.Failed(job.message ?: "Stillwater could not make the MIDI file.")
    else -> MidiExportState.Working
}

/**
 * "Convert to MIDI" (#97) for the MusicXML [musicXmlId]. Opening it is the request: the export is free and runs on
 * this device, and an unchanged score gives the file it already has. Closing it leaves the export running.
 */
@Composable
internal fun MidiExport(musicXmlId: String, onDismiss: () -> Unit, unsavedEdits: Boolean = false) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var jobId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(musicXmlId, attempt) {
        jobId = null
        error = null
        problem = null
        try {
            jobId = container.midiExports.request(musicXmlId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScoreToMidiException) {
            error = e.message
        } catch (_: Exception) {
            error = "Stillwater couldn't start the export. Try again."
        }
    }
    val jobs = remember(musicXmlId, jobId) {
        if (jobId == null) flowOf(null) else container.conversions.latest(musicXmlId, ConversionKind.MIDI)
    }
    val job by jobs.collectAsStateWithLifecycle(null)
    val transposed = remember(musicXmlId) { !container.transpositionStore.load(musicXmlId).isOriginal }

    var playing by remember { mutableStateOf(false) }
    val preview = remember { MidiPreview { playing = false } }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { preview.stop() }

    fun withFile(fileId: String, use: (File, String) -> Unit) {
        problem = null
        scope.launch {
            val found = exportedFile(container, fileId)
            if (found == null) problem = "The MIDI file is no longer in your library. Convert the score again." else use(found.first, found.second)
        }
    }
    MidiExportDialog(
        state = midiExportState(error, job?.takeIf { it.id == jobId }),
        playing = playing, unsavedEdits = unsavedEdits, transposed = transposed, problem = problem,
        onPlay = { fileId ->
            if (playing) preview.stop() else withFile(fileId) { file, _ ->
                playing = true
                if (!preview.start(file)) problem = "This device couldn't play the file. Share it or open it with another app."
            }
        },
        onShare = { fileId ->
            withFile(fileId) { file, title ->
                val target = shareable(context, container, file, title)
                if (target == null || !ShareFiles.start(context, listOf(target))) problem = "No app on this device can take this file."
            }
        },
        onOpenWith = { fileId ->
            withFile(fileId) { file, title ->
                val target = shareable(context, container, file, title)
                if (target == null || !openExternally(context, target)) problem = "No app on this device can open this file."
            }
        },
        onRetry = { attempt++ }, onDismiss = onDismiss,
    )
}

/** The export's file and title; null once it is gone. */
private suspend fun exportedFile(container: AppContainer, fileId: String): Pair<File, String>? = withContext(Dispatchers.IO) {
    val file = container.localLibrary.get(fileId) ?: return@withContext null
    container.localLibrary.mediaFileOrUri(file).first?.takeIf { it.exists() }?.let { it to file.title }
}

/** The file for another app under its score's name, rather than the name it is stored under. */
private fun shareable(context: Context, container: AppContainer, file: File, title: String): OpenTarget.External? = runCatching {
    val name = suggestedFileName(title.removeSuffix(" (MIDI)"), "mid")
    OpenTarget.External(FileProvider.getUriForFile(context, container.fileProviderAuthority, file, name).toString(), "audio/midi", name)
}.getOrNull()

/** Plays a MIDI file with Android's own synthesizer. [onStopped] runs whenever it stops, however that happens. */
private class MidiPreview(private val onStopped: () -> Unit) {
    private var player: MediaPlayer? = null

    fun start(file: File): Boolean {
        stop()
        val next = MediaPlayer()
        player = next
        return runCatching {
            next.setOnCompletionListener { stop() }
            next.setOnErrorListener { _, _, _ -> stop(); true }
            next.setDataSource(file.path)
            next.prepare() // a small local file
            next.start()
        }.onFailure { stop() }.isSuccess
    }

    fun stop() {
        val old = player ?: return
        player = null
        old.release()
        onStopped()
    }
}

@Composable
internal fun MidiExportDialog(
    state: MidiExportState,
    playing: Boolean,
    unsavedEdits: Boolean,
    transposed: Boolean,
    problem: String?,
    onPlay: (fileId: String) -> Unit,
    onShare: (fileId: String) -> Unit,
    onOpenWith: (fileId: String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sw.Sidebar,
        title = {
            Text(when (state) {
                MidiExportState.Working -> "Convert to MIDI"
                is MidiExportState.Ready -> "MIDI file ready"
                is MidiExportState.Failed -> "Couldn't convert to MIDI"
            })
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    MidiExportState.Working -> Text("Made on this device from the score's MusicXML, at no cost. You can close this; it carries on.")
                    is MidiExportState.Failed -> Text(state.message)
                    is MidiExportState.Ready -> {
                        Text("Repeats are written out in full" + if (state.measures > 0) ", ${state.measures} measures in all." else ".")
                        if (transposed) Text("It includes your playback transposition.")
                        if (unsavedEdits) Text("Your unsaved edits aren't in it. Save a version, then convert again.")
                        state.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        OutlinedButton(onClick = { onPlay(state.fileId) }) {
                            Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                            Text(if (playing) "Stop" else "Play")
                        }
                    }
                }
                problem?.let { Text(it, color = Sw.Danger) }
            }
        },
        confirmButton = {
            when (state) {
                MidiExportState.Working -> ProgressButton(label = "Converting…", running = true, onClick = {})
                is MidiExportState.Ready -> TextButton(onClick = { onShare(state.fileId) }) { Text("Share…") }
                is MidiExportState.Failed -> TextButton(onClick = onRetry) { Text("Try again") }
            }
        },
        dismissButton = {
            Row {
                if (state is MidiExportState.Ready) TextButton(onClick = { onOpenWith(state.fileId) }) { Text("Open with…") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

/** For a page that hasn't been read into MusicXML yet: MIDI needs that first, and it is the part that may cost money. */
@Composable
internal fun MidiNeedsMusicXmlDialog(onConvert: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sw.Sidebar,
        title = { Text("Convert to MusicXML first") },
        text = {
            Text(
                "MIDI is made from a score's MusicXML, and this score has none yet. Reading the pages uses your AI provider, " +
                    "which may charge. You'll see the details before anything is sent. Turning the MusicXML into MIDI is then free.",
            )
        },
        confirmButton = { TextButton(onClick = onConvert) { Text("Convert to MusicXML…") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}
