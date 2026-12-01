package app.stillwater.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.score.SavedScore
import app.stillwater.score.ScoreConversions
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Convert to MusicXML…" (#71): sends this page or every page, one line of music at a time, to the person's vision
 * AI connection and saves the draft next to the score. The result lists what to check.
 */
@Composable
internal fun ConvertScoreDialog(
    conversions: ScoreConversions,
    title: String,
    sourceId: String,
    folderId: Long?,
    pageCount: Int,
    currentPage: Int,
    render: suspend (page: Int) -> android.graphics.Bitmap?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var connection by remember { mutableStateOf<AiConnectionEntity?>(null) }
    var checked by remember { mutableStateOf(false) }
    var allPages by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<SavedScore?>(null) }
    LaunchedEffect(Unit) { connection = conversions.connection(); checked = true }
    val running = job != null

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        containerColor = Sw.Sidebar,
        title = { Text("Convert to MusicXML") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val done = saved
                when {
                    done != null -> {
                        Text("Saved \"$title (MusicXML)\" next to this score: ${done.draft.measures} measures from ${done.draft.lines} lines.")
                        if (done.draft.warnings.isEmpty()) {
                            Text("Nothing looked wrong, but check it against the page before you rely on it.", color = Sw.TextDim)
                        } else {
                            Text("Check these:", style = MaterialTheme.typography.titleSmall)
                            done.draft.warnings.take(8).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                            if (done.draft.warnings.size > 8) Text("…and ${done.draft.warnings.size - 8} more.", color = Sw.TextDim)
                        }
                        Text("Open it from the library in MuseScore or another notation app to review and fix it.",
                            color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    !checked -> Text("Checking your AI connection…", color = Sw.TextDim)
                    connection == null -> Text(
                        "This needs an AI connection that can see images. Add one in Settings › AI (OpenRouter, Gemini, " +
                            "ChatGPT or Claude all work), then try again.",
                    )
                    else -> {
                        Text("Each line of music is sent to ${connection!!.name} (${connection!!.model}) and turned into a " +
                            "MusicXML draft. It works best on clear printed parts for one instrument, and it can make mistakes.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !allPages, enabled = !running, onClick = { allPages = false },
                                label = { Text("This page") })
                            FilterChip(selected = allPages, enabled = !running, onClick = { allPages = true },
                                label = { Text("All $pageCount pages") })
                        }
                        Text("Requests are billed by your AI provider. Keep this screen open while it runs.",
                            color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
                error?.let { Text(it, color = Sw.Danger) }
            }
        },
        confirmButton = {
            when {
                saved != null || (checked && connection == null) -> TextButton(onClick = onDismiss) { Text("Done") }
                checked -> ProgressButton(
                    label = "Convert", running = running, progress = progress,
                    runningLabel = "Reading the music…",
                    onCancel = { job?.cancel() },
                    onClick = {
                        error = null
                        progress = 0f
                        val pages = if (allPages) (0 until pageCount).toList() else listOf(currentPage)
                        job = scope.launch {
                            try {
                                saved = conversions.convertAndSave(title, sourceId, folderId, pages.size, render = { i ->
                                    render(pages[i]) ?: throw AiProviderException("The score closed before it was read.")
                                }, onProgress = { progress = it })
                            } catch (e: CancellationException) {
                                error = "Stopped. Nothing was saved."
                            } catch (e: AiProviderException) {
                                error = e.message
                            } catch (e: Exception) {
                                error = "Couldn't convert this score (${e.message ?: e.javaClass.simpleName})."
                            } finally {
                                job = null
                                progress = null
                            }
                        }
                    },
                )
            }
        },
        dismissButton = { if (!running && saved == null) TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
