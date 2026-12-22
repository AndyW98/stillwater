package app.stillwater.ui.convert

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.conversions.BulkScore
import app.stillwater.conversions.BulkStarted
import app.stillwater.conversions.ConvertedState
import app.stillwater.ui.Screen
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw

@Composable
fun BulkConvertScreen(screen: Screen.BulkConvert, onBack: () -> Unit, onStarted: (BulkStarted) -> Unit) {
    val c = appContainer()
    val vm = viewModel(key = "bulk-convert") {
        BulkConvertViewModel(c.bulkConversions, c.scoreConversions::connection) { c.aiClient.enabled }
    }
    LaunchedEffect(screen) { vm.open(screen) }
    val review by vm.review.collectAsStateWithLifecycle()
    BulkConvertContent(
        review, onBack = onBack, onFilter = vm::setFilter, onTick = vm::setTicked, onTickAll = vm::setAllTicked,
        onStart = { vm.start(onStarted) },
    )
}

/** What a listed score needs the person to know, if anything. */
internal fun bulkNote(score: BulkScore): String? = when {
    score.savedDraft != null -> "Draft ready to save, nothing is sent"
    score.sentBefore -> "Sent before, may be charged again"
    score.outdated -> "Update available, makes a new draft"
    score.converted == ConvertedState.ALL_PAGES -> "Already converted, makes a new draft"
    score.converted == ConvertedState.SOME_PAGES -> "Only some pages converted so far"
    !score.markedAsMusic -> "File type not set"
    else -> null
}

/** The review and explicit confirmation before a bulk conversion (#121). */
@Composable
internal fun BulkConvertContent(
    review: BulkReview,
    onBack: () -> Unit,
    onFilter: (BulkFilter) -> Unit,
    onTick: (id: String, on: Boolean) -> Unit,
    onTickAll: (Boolean) -> Unit,
    onStart: () -> Unit,
) {
    val rowWidth = Modifier.widthIn(max = 860.dp).fillMaxWidth()
    val allTicked = review.listed.isNotEmpty() && review.chosen.size == review.listed.size
    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(if (review.convertAll) "Convert all PDFs" else "Convert to MusicXML", style = MaterialTheme.typography.titleLarge)
                Text("Review before anything is sent", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val plan = review.plan
            if (plan == null) {
                item { Text("Checking your scores…", rowWidth.padding(12.dp), color = Sw.TextDim) }
                return@LazyColumn
            }
            item {
                FlowRow(rowWidth.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BulkFilter.entries.forEach { f ->
                        FilterChip(review.filter == f, { onFilter(f) }, { Text(f.label) }, enabled = !review.starting)
                    }
                }
            }
            if (review.listed.isEmpty()) {
                item {
                    Text(
                        when {
                            review.filter == BulkFilter.OUTDATED -> "None of these scores are outdated."
                            review.alreadyConverted > 0 -> "Every score here is already converted. Choose All scores to convert one again."
                            else -> "There are no scores to convert here."
                        },
                        rowWidth.padding(12.dp), color = Sw.TextDim,
                    )
                }
            } else {
                item {
                    Row(rowWidth, verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("${review.chosen.size} of ${review.listed.size} selected", Modifier.weight(1f))
                        TextButton(onClick = { onTickAll(!allTicked) }, enabled = !review.starting) {
                            Text(if (allTicked) "Deselect all" else "Select all")
                        }
                    }
                }
                items(review.listed, key = { it.id }) { score ->
                    ScoreRow(score, score.id in review.ticked, !review.starting, rowWidth) { onTick(score.id, it) }
                }
                if (review.alreadyConverted > 0) item {
                    Text("${scores(review.alreadyConverted)} already converted, not listed.", rowWidth.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                }
            }
            if (plan.skipped.isNotEmpty()) {
                item { SectionLabel("Can't be converted (${plan.skipped.size})", rowWidth.padding(top = 8.dp)) }
                items(plan.skipped, key = { "skipped-" + it.id }) { skip ->
                    Column(rowWidth.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(skip.title, style = MaterialTheme.typography.bodyMedium, color = Sw.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(skip.reason.label, style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
                    }
                }
            }
        }
        if (review.plan != null) StartPanel(review, onStart)
    }
}

@Composable
private fun ScoreRow(score: BulkScore, ticked: Boolean, enabled: Boolean, modifier: Modifier, onTick: (Boolean) -> Unit) {
    Surface(color = Sw.Card, shape = MaterialTheme.shapes.medium, modifier = modifier.padding(vertical = 3.dp)) {
        Row(
            Modifier.toggleable(ticked, enabled = enabled, role = Role.Checkbox, onValueChange = onTick).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(ticked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(score.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(pages(score.pages), bulkNote(score)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
            }
        }
    }
}

/** Where the pages go and what they may cost, right above the button that sends them. */
@Composable
private fun StartPanel(review: BulkReview, onStart: () -> Unit) {
    Surface(color = Sw.Sidebar, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 860.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val connection = review.connection
                when {
                    connection == null -> Text("Add an AI connection that can see images in Settings › AI, then come back.")
                    review.pagesToSend > 0 -> {
                        Text("Sends ${pages(review.pagesToSend)} to ${connection.name} (${connection.model}).",
                            style = MaterialTheme.typography.titleSmall)
                        Text("A page usually takes one request for each line of music. Your provider may charge for every request. " +
                            "Stillwater doesn't know its prices, so try one score first if you're not sure.",
                            style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                    }
                    review.chosen.isNotEmpty() -> Text("These drafts are already on this device. Nothing is sent.")
                }
                val again = review.chosen.count { it.converted == ConvertedState.ALL_PAGES && it.savedDraft == null }
                if (again > 0) Text("${scores(again)} will be converted again. Note corrections in the current MusicXML aren't copied to the new draft.",
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                review.error?.let { Text(it, color = Sw.Danger) }
                ProgressButton(
                    label = if (review.chosen.isEmpty()) "Convert" else "Convert ${scores(review.chosen.size)}",
                    onClick = onStart, running = review.starting, runningLabel = "Queueing…", enabled = review.canStart,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}
