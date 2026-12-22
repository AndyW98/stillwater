package app.stillwater.ui.midi

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import app.stillwater.AppContainer
import app.stillwater.core.model.IngestStatus
import app.stillwater.source.OpenTarget
import app.stillwater.source.fileExtension
import app.stillwater.ui.CreateDocumentOfType
import app.stillwater.ui.ResolverIo
import app.stillwater.ui.UiEvent
import app.stillwater.ui.appContainer
import app.stillwater.ui.saveCopy
import app.stillwater.ui.suggestedFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIDI_TYPE = "audio/midi"

/**
 * This device's MIDI file [fileId] for another app: the stored file itself, under its title rather than the name it
 * is stored under (#104). Null when it is gone or not ready.
 */
internal suspend fun midiTarget(context: Context, container: AppContainer, fileId: String): OpenTarget.External? = withContext(Dispatchers.IO) {
    val row = container.localLibrary.get(fileId)?.takeIf { it.status == IngestStatus.READY } ?: return@withContext null
    val (file, uri) = container.localLibrary.mediaFileOrUri(row)
    val name = suggestedFileName(row.title.removeSuffix(" (MIDI)"), extension(file?.name ?: uri))
    val shared = when {
        file == null -> uri
        !file.exists() -> null
        else -> runCatching { FileProvider.getUriForFile(context, container.fileProviderAuthority, file, name).toString() }.getOrNull()
    }
    shared?.let { OpenTarget.External(it, MIDI_TYPE, name) }
}

private fun extension(name: String?): String =
    name?.let { fileExtension(it.substringAfterLast('/')) }?.lowercase()?.takeIf { it == "midi" } ?: "mid"

/**
 * "Save a copy": asks where with Android's own picker, then copies the stored bytes there unchanged. [onDone] gets
 * null when it worked, else what went wrong; it isn't called when the person cancels.
 */
@Composable
internal fun rememberMidiSaver(onDone: (error: String?) -> Unit): (fileId: String, name: String) -> Unit {
    val container = appContainer()
    val io = ResolverIo(LocalContext.current.applicationContext.contentResolver)
    val done by rememberUpdatedState(onDone)
    // Survives the app being closed behind the picker.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(CreateDocumentOfType()) { destination ->
        val fileId = pending.also { pending = null }
        // Not the screen's scope: leaving the screen must not cut the copy short.
        if (destination != null && fileId != null) container.appScope.launch {
            val error = saveCopy(container.localLibrary, fileId, destination.toString(), io)
            withContext(Dispatchers.Main) { done(error) }
        }
    }
    return { fileId, name ->
        pending = fileId
        runCatching { picker.launch(UiEvent.SaveCopy(fileId, name, MIDI_TYPE)) }.onFailure {
            pending = null
            done("This device has no app to choose a place with")
        }
    }
}
