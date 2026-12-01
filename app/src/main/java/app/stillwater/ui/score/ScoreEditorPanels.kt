package app.stillwater.ui.score

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stillwater.score.Articulation
import app.stillwater.score.Barline
import app.stillwater.score.Clef
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.ScoreEditor
import app.stillwater.score.ScoreSettings
import app.stillwater.score.Transposition
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.theme.Sw

/**
 * The editing panel under the score (#73): **Note** (the selected note's properties) and **Measure** (its measure),
 * with undo/redo and Save version. [revision] makes it read the editor afresh after each change.
 */
@Composable
internal fun EditPanel(e: ScoreEditor, revision: Int, saving: Boolean, onChanged: () -> Unit, onSave: () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") revision
    var tab by rememberSaveable { mutableIntStateOf(0) }
    fun act(block: () -> Unit) { block(); onChanged() }
    val problems = e.problems()
    Column(
        Modifier.fillMaxWidth().background(Sw.Card)
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * .45f).dp),
    ) {
        PrimaryTabRow(selectedTabIndex = tab, containerColor = Sw.Card) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Note") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Measure") })
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (e.selectedNote() == null) {
                Text("Tap a note or rest in the score to select it.", color = Sw.TextDim)
            } else if (tab == 0) NoteProperties(e, ::act) else MeasureProperties(e, ::act)
            problems.firstOrNull()?.let {
                Text(it + if (problems.size > 1) " (and ${problems.size - 1} more)" else "", style = MaterialTheme.typography.bodySmall, color = Sw.Danger)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = e.canUndo, onClick = { act { e.undo() } }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
            IconButton(enabled = e.canRedo, onClick = { act { e.redo() } }) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
            Text(if (e.isDirty) "Unsaved changes" else "Saved", Modifier.weight(1f).padding(start = 8.dp), color = Sw.TextDim,
                style = MaterialTheme.typography.bodySmall)
            ProgressButton(label = "Save version", running = saving, runningLabel = "Saving…", enabled = e.isDirty, onClick = onSave)
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = Sw.TextDim)

@Composable
private fun Chips(content: @Composable () -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }

@Composable
private fun NoteProperties(e: ScoreEditor, act: (() -> Unit) -> Unit) {
    val n = e.selectedNote() ?: return
    Text(
        "${if (n.isRest) "Rest" else "Note"} ${n.index + 1} · measure ${n.measure + 1}",
        style = MaterialTheme.typography.titleSmall,
    )
    if (!n.isRest) {
        val step = n.step ?: 'B'
        val octave = n.octave ?: 4
        Label("Pitch")
        Chips {
            "CDEFGAB".forEach { s ->
                FilterChip(selected = s == step, onClick = { act { e.setPitch(s, octave, null) } }, label = { Text(s.toString()) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Octave")
            TextButton(onClick = { act { e.setPitch(step, octave - 1, null) } }) { Text("−") }
            Text(octave.toString())
            TextButton(onClick = { act { e.setPitch(step, octave + 1, null) } }) { Text("+") }
        }
        Label("Accidental")
        Chips {
            FilterChip(selected = false, onClick = { act { e.setAccidental(null) } }, label = { Text("From key") })
            listOf(-1 to "♭", 0 to "♮", 1 to "♯").forEach { (alter, label) ->
                FilterChip(selected = n.alter == alter, onClick = { act { e.setAccidental(alter) } }, label = { Text(label) })
            }
        }
    }
    Label("Length")
    Chips {
        LENGTH_CHOICES.forEach { (type, label) ->
            FilterChip(selected = n.type == type, onClick = { act { e.setLength(type, n.dots) } }, label = { Text(label) })
        }
    }
    Chips {
        (0..2).forEach { d ->
            FilterChip(selected = n.dots == d, enabled = n.type != null, onClick = { act { e.setLength(n.type!!, d) } },
                label = { Text(when (d) { 0 -> "No dot"; 1 -> "Dotted"; else -> "Double-dotted" }) })
        }
    }
    if (!n.isRest) {
        Label("Marks")
        Chips {
            FilterChip(selected = n.tiedToNext, onClick = { act { e.setTie(!n.tiedToNext) } }, label = { Text("Tie to next") })
            Articulation.entries.forEach { a ->
                val on = a in n.articulations
                FilterChip(selected = on, onClick = { act { e.setArticulation(a, !on) } }, label = { Text(a.label) })
            }
        }
        Label("Dynamic")
        Chips {
            FilterChip(selected = n.dynamic == null, onClick = { act { e.setDynamic(null) } }, label = { Text("None") })
            MusicXmlScore.DYNAMICS.forEach { d ->
                FilterChip(selected = n.dynamic == d, onClick = { act { e.setDynamic(d) } }, label = { Text(d) })
            }
        }
    }
    Label("Change")
    Chips {
        TextButton(onClick = { act { e.toggleRest() } }) { Text(if (n.isRest) "Make a note" else "Make a rest") }
        TextButton(onClick = { act { e.insertBefore() } }) { Text("Insert before") }
        TextButton(onClick = { act { e.insertAfter() } }) { Text("Insert after") }
        TextButton(onClick = { act { e.delete() } }) { Text("Delete", color = Sw.Danger) }
    }
}

@Composable
private fun MeasureProperties(e: ScoreEditor, act: (() -> Unit) -> Unit) {
    val m = e.measure() ?: return
    val settings = e.settings()
    Text("Measure ${m + 1} of ${e.measureCount()}", style = MaterialTheme.typography.titleSmall)
    Chips {
        TextButton(onClick = { act { e.insertMeasure(after = false) } }) { Text("Insert before") }
        TextButton(onClick = { act { e.insertMeasure(after = true) } }) { Text("Insert after") }
        TextButton(enabled = e.measureCount() > 1, onClick = { act { e.deleteMeasure() } }) { Text("Delete measure", color = Sw.Danger) }
    }
    Label("Barline at the end")
    Chips {
        val current = e.barline()
        Barline.entries.forEach { b ->
            FilterChip(selected = current == b, onClick = { act { e.setBarline(b) } }, label = { Text(b.label) })
        }
    }
    val (startRepeat, endRepeat) = e.repeats() ?: (false to false)
    Chips {
        FilterChip(selected = startRepeat, onClick = { act { e.setRepeat(start = true, on = !startRepeat) } }, label = { Text("Repeat from here") })
        FilterChip(selected = endRepeat, onClick = { act { e.setRepeat(start = false, on = !endRepeat) } }, label = { Text("Repeat back at the end") })
    }
    Label("From this measure on")
    Chips {
        KeyPicker(settings.fifths, settings.minor, "Key") { f, minor -> act { e.setKeyHere(f, minor) } }
        TimePicker(settings.beats, settings.beatType) { b, t -> act { e.setTimeHere(b, t) } }
        ChoicePicker("Clef", Clef.entries, settings.clef, { it.label }) { c -> act { e.setClefHere(c) } }
    }
}

/** Global settings of the score (#73), applied as one undoable edit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoreSettingsSheet(current: ScoreSettings, onApply: (ScoreSettings) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(current) }
    var tempoText by remember { mutableStateOf(current.tempo?.toString().orEmpty()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sw.Sidebar) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Score settings", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(draft.title, { draft = draft.copy(title = it) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
            OutlinedTextField(draft.composer, { draft = draft.copy(composer = it) }, Modifier.fillMaxWidth(), label = { Text("Composer") }, singleLine = true)
            OutlinedTextField(draft.instrument, { draft = draft.copy(instrument = it) }, Modifier.fillMaxWidth(), label = { Text("Instrument") }, singleLine = true)
            Chips {
                ChoicePicker("Transposition", Transposition.entries, draft.transposition, { it.label }) { draft = draft.copy(transposition = it) }
            }
            Text("Key: correcting a misread key re-spells the notes that have no written accidental.",
                style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
            Chips {
                KeyPicker(draft.fifths, draft.minor, "Key") { f, minor -> draft = draft.copy(fifths = f, minor = minor) }
                TimePicker(draft.beats, draft.beatType) { b, t -> draft = draft.copy(beats = b, beatType = t) }
                ChoicePicker("Clef", Clef.entries, draft.clef, { it.label }) { draft = draft.copy(clef = it) }
            }
            OutlinedTextField(
                tempoText, { tempoText = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                label = { Text("Tempo (quarter notes per minute, optional)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onApply(draft.copy(tempo = tempoText.toIntOrNull()?.takeIf { it in 20..400 })) }) { Text("Apply") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

/** A chip showing [label]: value that opens a menu of [options]. */
@Composable
private fun <T> ChoicePicker(label: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        FilterChip(selected = false, onClick = { open = true }, label = { Text("$label: ${name(selected)}") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(name(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

@Composable
private fun KeyPicker(fifths: Int, minor: Boolean, label: String, onPick: (Int, Boolean) -> Unit) {
    val keys = (-7..7).flatMap { f -> listOf(f to false, f to true) }
    ChoicePicker(label, keys, fifths to minor, { (f, m) -> keyName(f, m) }) { (f, m) -> onPick(f, m) }
}

@Composable
private fun TimePicker(beats: Int, beatType: Int, onPick: (Int, Int) -> Unit) {
    val times = listOf(2 to 4, 3 to 4, 4 to 4, 5 to 4, 6 to 4, 2 to 2, 3 to 2, 3 to 8, 6 to 8, 9 to 8, 12 to 8, 5 to 8, 7 to 8)
    val current = beats to beatType
    ChoicePicker("Time", (if (current in times) times else times + current), current, { (b, t) -> "$b/$t" }) { (b, t) -> onPick(b, t) }
}

/** "G major", "E minor" for a key signature of [fifths] sharps (negative: flats). */
internal fun keyName(fifths: Int, minor: Boolean): String {
    val majors = listOf("C♭", "G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯")
    val minors = listOf("A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯", "A♯")
    val i = (fifths + 7).coerceIn(0, 14)
    return if (minor) "${minors[i]} minor" else "${majors[i]} major"
}

private val LENGTH_CHOICES = listOf(
    "whole" to "Whole", "half" to "Half", "quarter" to "Quarter", "eighth" to "Eighth", "16th" to "16th", "32nd" to "32nd",
)
