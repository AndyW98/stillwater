package app.stillwater.ui.reader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * "Sheet music → MusicXML" from a photo (#71): choose a photo or take one with the camera, then convert it with the
 * person's vision AI connection. The photo is staged in the app first (picker access can end before the library copies
 * it); it joins the library with the MusicXML only if the conversion succeeds.
 */
@Composable
internal fun SheetMusicPhotoButtons(folderId: Long?, onOpenFile: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var staged by remember { mutableStateOf<Pair<File, String>?>(null) }
    var camera by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            error = null
            val file = withContext(Dispatchers.IO) { runCatching { copyToStaging(context, uri, container.storage.newCaptureInput()) }.getOrNull() }
            if (file == null) error = "Couldn't read that photo." else staged = file to (displayName(context, uri) ?: defaultTitle())
        }
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = camera ?: return@rememberLauncherForActivityResult
        camera = null
        if (ok && file.length() > 0) staged = file to defaultTitle() else file.delete()
    }

    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        Text("Sheet music to MusicXML", style = MaterialTheme.typography.titleSmall)
        Text("Turn a photo of a printed part into a MusicXML draft with your AI connection.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text("Choose a photo") }
            OutlinedButton(onClick = {
                error = null
                val file = runCatching { container.storage.newCaptureInput() }.getOrNull()
                if (file == null) { error = "Couldn't prepare the camera."; return@OutlinedButton }
                camera = file
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                runCatching { take.launch(uri) }.onFailure { file.delete(); camera = null; error = "No camera app is available." }
            }) { Text("Take a photo") }
        }
        Text("Hold the phone level over a flat, well-lit page.", style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
        error?.let { Text(it, color = Sw.Danger) }
    }

    staged?.let { (file, title) ->
        var finished by remember(file) { mutableStateOf(false) }
        ConvertScoreDialog(
            title = title, pageCount = 1, currentPage = 0,
            findConnection = container.scoreConversions::connection,
            convert = { _, onProgress ->
                container.scoreConversions.convertPhoto(file, title, folderId, onProgress).also { finished = true }
            },
            onDismiss = {
                if (!finished) file.delete() // never converted: drop the staged copy
                staged = null
            },
            savedWhere = "with the photo in your library",
            awaitReady = container.scoreConversions::awaitReady,
            openFile = onOpenFile,
        )
    }
}

private fun copyToStaging(context: Context, uri: Uri, target: File): File {
    try {
        (context.contentResolver.openInputStream(uri) ?: error("no stream")).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    } catch (e: Exception) {
        target.delete()
        throw e
    }
}

private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

private fun defaultTitle() = "Sheet music " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())
