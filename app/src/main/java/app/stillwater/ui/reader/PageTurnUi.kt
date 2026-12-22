package app.stillwater.ui.reader

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.theme.Sw
import kotlin.math.roundToInt

/** Keeps [AutoTurn.upcoming] right for this layout: it depends on what each step shows. */
@Composable
internal fun TurnPreview(turns: AutoTurn, seq: PageSequencer, dividers: HalfDividers, concert: Boolean) {
    val currentDividers by rememberUpdatedState(dividers)
    val on by turns.enabled.collectAsStateWithLifecycle()
    val lead by turns.lead.collectAsStateWithLifecycle()
    LaunchedEffect(turns, seq, concert) {
        snapshotFlow { turns.preview(seq, currentDividers, concert, on, lead) }.collect(turns::show)
    }
}

/** A small flag pointing onwards from [top]: the page turns here. */
internal fun turnFlag(top: Offset, size: Float) = Path().apply {
    moveTo(top.x, top.y)
    lineTo(top.x + size, top.y + size / 2)
    lineTo(top.x, top.y + size)
    close()
}

private fun bars(n: Int) = if (n == 1) "1 bar" else "$n bars"

/** What automatic turning is doing, for the play bar; null when there's nothing to say beyond the default. */
internal fun pageTurnStatus(on: Boolean, lead: Int, paused: Boolean, next: UpcomingTurn?): String? = when {
    !on -> "Pages stay until you turn them"
    paused -> "Paused: you turned the page"
    lead == 0 -> null
    next == null -> "Turns ${bars(lead)} ahead"
    next.restOfPage -> if (next.early == 0) "Turns when the music reaches the bottom half" else "Shows the rest of page ${next.toPage + 1} at bar ${next.atBar + 1}"
    next.early == 0 -> "Turns to page ${next.toPage + 1} when the music gets there"
    else -> "Turns to page ${next.toPage + 1} at bar ${next.atBar + 1}"
}

/** One tap switches automatic turns off, next to the turn that is coming. Hidden while they are at their default. */
@Composable
internal fun PageTurnRow(view: PlayAlongView) {
    val on by view.prefs.turnPages.collectAsStateWithLifecycle()
    val lead by view.prefs.turnLead.collectAsStateWithLifecycle()
    val turns = view.autoTurn
    val status = pageTurnStatus(on, lead, turns.paused, turns.upcoming) ?: return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            on, {
                view.prefs.setTurnPages(!on)
                if (!on) turns.follow()
            }, { Text("Auto-turn") },
        )
        Text(status, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
        if (on && turns.paused) TextButton(onClick = view::resumeTurns) { Text("Follow the music") }
    }
}

@Composable
internal fun PageTurnDialog(prefs: PlayAlongPrefs, onDismiss: () -> Unit) {
    val on by prefs.turnPages.collectAsStateWithLifecycle()
    val lead by prefs.turnLead.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Automatic page turns") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = prefs::setTurnPages),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Turn pages with the music", Modifier.weight(1f))
                    Switch(on, onCheckedChange = null)
                }
                val label = if (lead == 0) "When the music reaches the next page" else "${bars(lead)} before the next page"
                Text(label, color = if (on) Sw.Text else Sw.TextDim)
                Slider(
                    value = lead.toFloat(), onValueChange = { prefs.setTurnLead(it.roundToInt()) }, enabled = on,
                    valueRange = TurnAhead.LEADS.first.toFloat()..TurnAhead.LEADS.last.toFloat(),
                    steps = TurnAhead.LEADS.last - TurnAhead.LEADS.first - 1,
                    modifier = Modifier.semantics { contentDescription = "Bars ahead"; stateDescription = label },
                )
                Text(
                    "Your own turns always win. Pages with few bars turn later than this, so you see them for at least " +
                        "half their bars. In Concert Mode pages turn only when the music gets there.",
                    color = Sw.TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}
