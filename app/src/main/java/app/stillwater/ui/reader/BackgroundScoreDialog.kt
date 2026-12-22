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
import app.stillwater.score.CurrentScoreConversion
import app.stillwater.score.ScoreConversionStatus
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.theme.Sw
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun ScoreConversionStatus.label(): String = when (this) {
    is ScoreConversionStatus.Queued -> "MusicXML conversion queued"
    is ScoreConversionStatus.Running -> when {
        saving -> "Saving MusicXML draft…"
        percent != null -> "Reading sheet music… $percent%"
        else -> "Reading sheet music…"
    }
    is ScoreConversionStatus.Complete -> "MusicXML draft ready"
    is ScoreConversionStatus.Failed -> if (savedDraft != null) "MusicXML draft needs saving" else "MusicXML conversion stopped"
}

/** The PDF reader can dismiss this dialog as soon as the unique background job is queued. */
@Composable
internal fun BackgroundScoreDialog(
    pageCount: Int,
    currentPage: Int,
    snapshot: CurrentScoreConversion?,
    findConnection: suspend () -> AiConnectionEntity?,
    enqueue: suspend (start: Int, count: Int, connection: AiConnectionEntity) -> Unit,
    saveDraft: suspend (UUID) -> Unit,
    cancel: (UUID) -> Unit,
    onDismiss: () -> Unit,
    onQueued: () -> Unit,
    onOpenFile: ((String) -> Unit)?,
    /** Set when replacing an existing MusicXML (#120): goes straight to the approval and says what happens to it. */
    again: ConvertAgain? = null,
) {
    val status = snapshot?.status
    val failed = status as? ScoreConversionStatus.Failed
    val done = status as? ScoreConversionStatus.Complete
    val running = status as? ScoreConversionStatus.Running
    val active = running != null || status is ScoreConversionStatus.Queued
    var confirmStop by remember(status?.id) { mutableStateOf(false) }
    var startAnother by remember(status?.id) { mutableStateOf(again != null && done != null) }
    var connection by remember { mutableStateOf<AiConnectionEntity?>(null) }
    var connectionChecked by remember { mutableStateOf(false) }
    var allPages by remember { mutableStateOf(again != null && again.before?.pageCount != 1) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val choosing = snapshot != null && !active && failed?.savedDraft == null && (done == null || startAnother)
    LaunchedEffect(choosing) {
        if (choosing) {
            connection = findConnection()
            connectionChecked = true
        }
    }
    fun queue(action: suspend () -> Unit) {
        submitting = true
        error = false
        scope.launch {
            try {
                action()
                onQueued()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            } finally {
                submitting = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        containerColor = Sw.Sidebar,
        title = { Text(status?.label()?.takeUnless { active || startAnother } ?: "Convert to MusicXML") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    snapshot == null -> Text("Checking conversion status…")
                    confirmStop -> Text("Stillwater will stop this job. Your provider may finish and charge for requests already sent.")
                    active -> Text("You can close this dialog, keep reading, or leave this score while Stillwater works.")
                    done != null && !startAnother -> {
                        Text(if (done.measures > 0) "Saved ${done.measures} measures. Check the draft against the original." else "Check the draft against the original.")
                        done.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    }
                    else -> {
                        failed?.let { failure ->
                            Text(failure.message)
                            if (failure.savedDraft != null) Text("Finish saving the existing draft without another provider request.")
                            else if (failure.chargePossible) Text("The previous request may still be billed. Starting again may incur another charge.")
                        }
                        if (choosing && again != null) {
                            Text("Your original, its drawings and its place in concerts stay as they are. Stillwater keeps the current MusicXML " +
                                "and switches to the new one when it is ready.")
                            Text("Note corrections and transposition you made in the current MusicXML aren't copied to the new one.")
                        }
                        if (choosing) {
                            val approved = connection
                            when {
                                !connectionChecked -> Text("Checking your AI connection…")
                                approved == null -> Text("Add an AI connection that can see images in Settings › AI.")
                                else -> {
                                    Text("Send images of the selected pages to ${approved.name} (${approved.model}). Your provider may charge for the requests.")
                                    if (pageCount > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(!allPages, { allPages = false }, { Text(if (again != null) "Page ${currentPage + 1}" else "This page") }, enabled = !submitting)
                                        FilterChip(allPages, { allPages = true }, { Text("All $pageCount pages") }, enabled = !submitting)
                                    }
                                }
                            }
                        }
                    }
                }
                if (error) Text("Stillwater couldn't queue this job. Try again.", color = Sw.Danger)
            }
        },
        confirmButton = {
            val approved = connection
            when {
                confirmStop && active -> TextButton(onClick = {
                    status?.let { cancel(it.id) }
                    confirmStop = false
                    onDismiss()
                }) { Text("Stop conversion") }
                active -> ProgressButton(
                    label = status?.label().orEmpty(), running = true, progress = running?.percent?.div(100f), onClick = {},
                )
                done != null && !startAnother && onOpenFile != null -> TextButton(onClick = {
                    onDismiss()
                    onOpenFile(done.fileId)
                }) { Text("Open MusicXML") }
                failed?.savedDraft != null -> ProgressButton(
                    label = "Finish saving", running = submitting, runningLabel = "Queueing…",
                    onClick = { queue { saveDraft(failed.savedDraft) } },
                )
                choosing && approved != null -> ProgressButton(
                    label = if (failed?.chargePossible == true || startAnother) "Start new conversion" else "Convert",
                    running = submitting, runningLabel = "Queueing…", enabled = pageCount > 0,
                    onClick = { queue { enqueue(if (allPages) 0 else currentPage, if (allPages) pageCount else 1, approved) } },
                )
            }
        },
        dismissButton = {
            if (!submitting) Row {
                when {
                    confirmStop -> TextButton(onClick = { confirmStop = false }) { Text("Keep working") }
                    active && running?.saving != true -> TextButton(onClick = { confirmStop = true }) { Text("Stop…") }
                    done != null && !startAnother -> TextButton(onClick = { startAnother = true }) { Text("Convert again…") }
                }
                if (!confirmStop) TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
