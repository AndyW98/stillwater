package app.stillwater.ui.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.score.InstrumentPreset
import app.stillwater.score.PartInstrument
import app.stillwater.score.PartOverride
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.ScoreTransposition
import app.stillwater.score.signedSemitones
import app.stillwater.score.soundingLabel
import app.stillwater.score.writtenTransposeText
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Keeps one score's transposition across visits (#108): restores the saved one into [session], then saves every
 * change. The store is separate from the score file, which is never rewritten.
 */
@Composable
internal fun PersistTransposition(session: PlayAlongSession?, scoreKey: String) {
    if (session == null || scoreKey.isBlank()) return
    val store = appContainer().transpositionStore
    LaunchedEffect(session, scoreKey) {
        session.restoreTransposition(store.load(scoreKey))
        session.settings.map { it.transposition }.distinctUntilChanged().collect { store.save(scoreKey, it) }
    }
}

/** The chip or menu text for the active transposition: "Transpose" when there is none, else "Sounding −2 (B♭)". */
internal fun transpositionLabel(offset: Int, transposition: ScoreTransposition): String =
    if (offset == 0 && transposition.isOriginal) "Transpose" else soundingLabel(offset)

/**
 * Playback transposition and the score's instrument details (#108, #124). Everything here changes how the score
 * SOUNDS; the notation and the file are never changed. Written transposition (what the file says), playback
 * transposition (what you hear) and the MIDI program (which instrument sound) are labelled separately.
 */
@Composable
internal fun TranspositionDialog(session: PlayAlongSession, onDismiss: () -> Unit) {
    val settings by session.settings.collectAsStateWithLifecycle()
    val t = settings.transposition
    val part = session.focusPart(settings.voice)
    val instrument = session.instruments.getOrNull(part)
    var editing by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playback transposition") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = { session.setTransposition { ScoreTransposition() } }, enabled = !t.isOriginal) { Text("Reset to original") }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Changes how the notes sound. The notation and the file are not changed.",
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
                )
                Text(
                    "Part: ${instrument?.displayName ?: "Part ${part + 1}"}",
                    style = MaterialTheme.typography.titleSmall, color = Sw.Text, modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    "In the file: " + (instrument?.metadataSemitones?.let { "sounds ${signedSemitones(it)} semitones" } ?: "Not set (notes sound as written)"),
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
                )
                if (instrument?.percussion == true) {
                    Text("Percussion is never transposed.", style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                } else {
                    val chosen = t.parts[part]?.soundingSemitones
                    PresetRow("As in the file", chosen == null) { session.setTransposition { it.withPart(part, (it.parts[part] ?: PartOverride()).copy(soundingSemitones = null)) } }
                    InstrumentPreset.entries.forEach { preset ->
                        PresetRow("${preset.label} (${signedSemitones(preset.semitones)})", chosen == preset.semitones) {
                            session.setTransposition { it.withPart(part, (it.parts[part] ?: PartOverride()).copy(soundingSemitones = preset.semitones)) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Adjust", style = MaterialTheme.typography.labelLarge, color = Sw.Text, modifier = Modifier.padding(end = 8.dp))
                        Stepper("Adjustment", "${signedSemitones(t.adjustment)} semitones",
                            { session.setTransposition { it.withAdjustment(it.adjustment - 1) } },
                            { session.setTransposition { it.withAdjustment(it.adjustment + 1) } })
                    }
                }
                Text(
                    "Now: " + soundingLabel(session.soundingOffset(settings)),
                    style = MaterialTheme.typography.titleSmall, color = Sw.Accent, modifier = Modifier.padding(top = 8.dp),
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Instruments in this score", style = MaterialTheme.typography.titleSmall, color = Sw.Text)
                if (session.instruments.isEmpty()) Text("Not set", style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                session.instruments.forEach { inst ->
                    InstrumentDetails(inst, t)
                    val open = editing == inst.index
                    TextButton(onClick = { editing = if (open) null else inst.index }) {
                        Text(if (open) "Done editing" else "Edit instrument settings")
                    }
                    if (open) InstrumentEditor(session, inst, t)
                }
            }
        },
    )
}

@Composable
private fun PresetRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Sw.Text)
    }
}

@Composable
private fun Stepper(what: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onLess, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Remove, "$what lower") }
        Text(value, style = MaterialTheme.typography.labelLarge, color = Sw.Text)
        IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Add, "$what higher") }
    }
}

private fun notSet(value: Any?): String = value?.toString() ?: "Not set"

/** Read-only values as the file states them, with the override (if any) beside them. */
@Composable
private fun InstrumentDetails(inst: PartInstrument, t: ScoreTransposition) {
    val override = t.parts[inst.index]
    val lines = listOf(
        "Part name" to notSet(inst.name) + (inst.abbreviation?.let { " ($it)" } ?: ""),
        "Instrument" to notSet(inst.instrumentName) + (inst.instrumentId?.let { " [$it]" } ?: ""),
        "MIDI channel" to notSet(inst.midiChannel),
        "MIDI program (sound)" to notSet(inst.midiProgram) + (override?.midiProgram?.let { " → overridden: $it" } ?: ""),
        "Written transposition (in the file)" to inst.writtenTransposeText(),
        "Playback transposition (sounding)" to
            if (inst.percussion) "None (percussion)"
            else soundingLabel(t.effectiveFor(inst, inst.index)) + if (override?.soundingSemitones != null) " (overridden)" else "",
        "Clef" to (inst.clefs.joinToString("; ").ifBlank { "Not set" }),
        "Staves" to inst.staves.toString(),
    )
    Column(Modifier.padding(top = 6.dp)) {
        Text(inst.displayName, style = MaterialTheme.typography.labelLarge, color = Sw.Text)
        lines.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall, color = Sw.TextDim) }
    }
}

/** Explicit, reversible per-part changes, kept apart from the file. */
@Composable
private fun InstrumentEditor(session: PlayAlongSession, inst: PartInstrument, t: ScoreTransposition) {
    val override = t.parts[inst.index] ?: PartOverride()
    val sounding = override.soundingSemitones ?: inst.metadataSemitones ?: 0
    Column(Modifier.padding(start = 8.dp, bottom = 8.dp)) {
        if (!inst.percussion) {
            Text("Playback transposition (sounding)", style = MaterialTheme.typography.labelMedium, color = Sw.Text)
            Stepper("Sounding transposition", "${signedSemitones(sounding)} semitones",
                { session.setTransposition { it.withPart(inst.index, override.copy(soundingSemitones = sounding - 1)) } },
                { session.setTransposition { it.withPart(inst.index, override.copy(soundingSemitones = sounding + 1)) } })
            Text(
                "Presets: " + InstrumentPreset.entries.joinToString(", ") { it.short + " " + signedSemitones(it.semitones) },
                style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
            )
            InstrumentPreset.entries.forEach { preset ->
                TextButton(onClick = { session.setTransposition { it.withPart(inst.index, override.copy(soundingSemitones = preset.semitones)) } }) {
                    Text(preset.label)
                }
            }
        }
        val program = override.midiProgram ?: inst.midiProgram ?: 1
        Text("MIDI program (sound), 1 to 128", style = MaterialTheme.typography.labelMedium, color = Sw.Text)
        Stepper("MIDI program", program.toString(),
            { session.setTransposition { it.withPart(inst.index, override.copy(midiProgram = program - 1)) } },
            { session.setTransposition { it.withPart(inst.index, override.copy(midiProgram = program + 1)) } })
        TextButton(onClick = { session.setTransposition { it.withoutPart(inst.index) } }, enabled = t.parts.containsKey(inst.index)) {
            Text("Reset to imported")
        }
    }
}
