package app.stillwater.ui.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stillwater.conversions.ConversionBatchEntity
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.conversions.ConversionState
import app.stillwater.ui.components.EmptyState
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw

/** A batch with the jobs that still count: a job replaced by its retry is left out. */
data class ConversionBatchView(val batch: ConversionBatchEntity, val jobs: List<ConversionJobEntity>) {
    val total get() = jobs.size
    val completed get() = jobs.count { it.state == ConversionState.COMPLETED }
    val failed get() = jobs.count { it.state == ConversionState.FAILED || it.state == ConversionState.CANCELLED }
    val active get() = jobs.count { !it.state.finished }
    /** Unfinished scores whose pages were already sent: retrying them may be billed again. */
    val chargedAgain get() = jobs.count {
        (it.state == ConversionState.FAILED || it.state == ConversionState.CANCELLED) && it.chargePossible && !it.draftAvailable
    }
    val finished get() = active == 0

    /** Overall progress: finished items count whole, the running one by its percent. */
    val progress: Float get() = if (total == 0) 0f else jobs.sumOf { job ->
        if (job.state.finished) 1.0 else (job.progress ?: 0) / 100.0
    }.toFloat() / total

    val summary: String get() = buildList {
        add("$completed of $total done")
        if (failed > 0) add("$failed not finished")
        batch.providerLabel?.let { add(it) }
    }.joinToString(" · ")

    companion object {
        /** Groups jobs under their batches, newest batch first, items in the order they were selected. */
        fun group(batches: List<ConversionBatchEntity>, jobs: List<ConversionJobEntity>): List<ConversionBatchView> {
            val replaced = jobs.mapNotNull { it.retryOf }.toSet()
            val byBatch = jobs.filter { it.id !in replaced }.groupBy { it.batchId }
            return batches.sortedByDescending { it.createdAt }.mapNotNull { batch ->
                byBatch[batch.id]?.sortedWith(compareBy({ it.position }, { it.createdAt }))?.let { ConversionBatchView(batch, it) }
            }
        }
    }
}

/** Human-readable state of one conversion. */
fun conversionStatusText(job: ConversionJobEntity): String = when (job.state) {
    ConversionState.QUEUED -> if (job.dispatched) "Waiting to start…" else "Queued"
    ConversionState.RUNNING -> when {
        job.saving -> "Saving the draft…"
        job.progress != null -> "Converting ${job.progress}%"
        else -> "Converting…"
    }
    ConversionState.COMPLETED -> if (job.measures > 0) "Done · ${job.measures} measures" else "Done"
    ConversionState.FAILED -> "Failed: ${job.message ?: "unknown error"}"
    ConversionState.CANCELLED -> job.message ?: "Cancelled"
}

/** What the Conversions tab can do. The screen wires these to the shared coordinator. */
class ConversionActions(
    val cancel: (jobId: String) -> Unit,
    val cancelBatch: (batchId: String) -> Unit,
    /** Retry a job; [approveNewCharge] after the person agreed that pages may be billed again. */
    val retry: (jobId: String, approveNewCharge: Boolean) -> Unit,
    val open: (fileId: String) -> Unit,
    val clearFinished: () -> Unit,
    /** Retry a batch's failed and cancelled scores; without [approveNewCharge] those already sent are left alone. */
    val retryBatch: (batchId: String, approveNewCharge: Boolean) -> Unit = { _, _ -> },
)

/** The Conversions section of Downloads (#122): every conversion, however it was started. */
fun LazyListScope.conversionsSection(batches: List<ConversionBatchView>, actions: ConversionActions) {
    val rowWidth = Modifier.widthIn(max = 860.dp).fillMaxWidth()
    if (batches.isEmpty()) {
        item {
            EmptyState(
                Icons.Rounded.LibraryMusic, "No conversions",
                "Scores you convert to MusicXML or MIDI show up here while they're worked on, and for a while after.",
                modifier = Modifier.height(360.dp),
            )
        }
        return
    }
    if (batches.any { it.finished || it.jobs.any { job -> job.state.finished } }) {
        item {
            Row(rowWidth, horizontalArrangement = Arrangement.End) {
                TextButton(onClick = actions.clearFinished) { Text("Clear finished") }
            }
        }
    }
    val (running, done) = batches.partition { !it.finished }
    if (running.isNotEmpty()) item { SectionLabel("In progress", rowWidth) }
    items(running, key = { it.batch.id }) { BatchCard(it, actions) }
    if (done.isNotEmpty()) item { SectionLabel("Recent", rowWidth.padding(top = 8.dp)) }
    items(done, key = { it.batch.id }) { BatchCard(it, actions) }
}

@Composable
private fun BatchCard(view: ConversionBatchView, actions: ConversionActions) {
    if (view.total == 1) {
        JobRow(view.jobs.single(), actions, Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(vertical = 4.dp))
        return
    }
    var expanded by rememberSaveable(view.batch.id) { mutableStateOf(!view.finished) }
    var confirmCharge by rememberSaveable(view.batch.id) { mutableStateOf(false) }
    if (confirmCharge) {
        val again = view.chargedAgain
        AlertDialog(
            onDismissRequest = { confirmCharge = false },
            containerColor = Sw.Sidebar,
            title = { Text("Convert again?") },
            text = {
                Text("Pages of ${if (again == 1) "1 score" else "$again scores"} were already sent, so your provider may have " +
                    "charged for them. Converting again sends them again and may charge again.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCharge = false
                    actions.retryBatch(view.batch.id, true)
                }) { Text("Convert again") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmCharge = false }) { Text("Not now") }
                    if (view.failed > again) TextButton(onClick = {
                        confirmCharge = false
                        actions.retryBatch(view.batch.id, false)
                    }) { Text("Only the others") }
                }
            },
        )
    }
    Surface(
        color = Sw.Card, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(view.batch.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(view.summary, style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                    if (!view.finished) LinearProgressIndicator(progress = { view.progress }, modifier = Modifier.fillMaxWidth())
                }
                if (!view.finished) {
                    IconButton(onClick = { actions.cancelBatch(view.batch.id) }) {
                        Icon(Icons.Rounded.Close, "Cancel the rest", tint = Sw.TextMuted)
                    }
                }
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) "Hide items" else "Show items", tint = Sw.TextMuted,
                )
            }
            if (view.finished && view.failed > 0) {
                TextButton(
                    onClick = { if (view.chargedAgain > 0) confirmCharge = true else actions.retryBatch(view.batch.id, false) },
                    modifier = Modifier.align(Alignment.End),
                ) { Text("Retry ${view.failed} not finished") }
            }
            if (expanded) view.jobs.forEach { JobRow(it, actions, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun JobRow(job: ConversionJobEntity, actions: ConversionActions, modifier: Modifier) {
    var confirmCharge by rememberSaveable(job.id) { mutableStateOf(false) }
    Surface(color = Sw.CardHigh, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(job.sourceTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(job.kind.label, conversionStatusText(job)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (job.state == ConversionState.FAILED) Sw.Danger else Sw.TextMuted,
                )
                if (job.state == ConversionState.RUNNING) {
                    val p = job.progress
                    if (p != null) LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            when {
                !job.state.finished -> IconButton(onClick = { actions.cancel(job.id) }) {
                    Icon(Icons.Rounded.Close, "Cancel", tint = Sw.TextMuted)
                }
                job.state == ConversionState.COMPLETED && job.resultFileId != null ->
                    IconButton(onClick = { actions.open(job.resultFileId) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open ${job.kind.label}") }
                else -> IconButton(onClick = {
                    // A saved draft is only saved again; otherwise re-sending pages that were sent may be billed again.
                    if (job.chargePossible && !job.draftAvailable) confirmCharge = true else actions.retry(job.id, false)
                }) { Icon(Icons.Rounded.Refresh, "Retry") }
            }
        }
    }
    if (confirmCharge) {
        AlertDialog(
            onDismissRequest = { confirmCharge = false },
            containerColor = Sw.Sidebar,
            title = { Text("Convert again?") },
            text = { Text("Pages of ${job.sourceTitle} were already sent, so your provider may have charged for them. Converting again sends them again and may charge again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCharge = false
                    actions.retry(job.id, true)
                }) { Text("Convert again") }
            },
            dismissButton = { TextButton(onClick = { confirmCharge = false }) { Text("Not now") } },
        )
    }
}
