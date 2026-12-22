package app.stillwater.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import app.stillwater.data.db.MusicLabelDefaults
import app.stillwater.data.db.MusicLabelKind
import app.stillwater.data.local.MusicLabel
import app.stillwater.ui.theme.Sw

/** What each kind is called on screen: singular, then the "New …" action. */
internal fun MusicLabelKind.title() = when (this) {
    MusicLabelKind.GROUP -> "Group"
    MusicLabelKind.COMPOSER -> "Composer"
    MusicLabelKind.INSTRUMENT -> "Instrument"
    MusicLabelKind.GENRE -> "Genre"
}

/**
 * Shown above the list with the Sheet music filter (#68): your groups (tap to browse one, long-press to rename, hide or
 * delete), Favourites, New group, then Composer, Instrument and Genre filters that combine. Labels hidden from the library aren't shown.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicBar(
    labels: List<MusicLabel>,
    filter: MusicFilter,
    onFilter: (MusicFilter) -> Unit,
    onCreate: (MusicLabelKind, String) -> Unit,
    onRename: (MusicLabel, String) -> Unit,
    onHide: (MusicLabel, Boolean) -> Unit,
    onDelete: (MusicLabel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = labels.filter { !it.hidden }
    var naming by remember { mutableStateOf<Pair<MusicLabelKind, MusicLabel?>?>(null) } // kind, label being renamed
    var managing by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(filter.group == null && !filter.favorites, { onFilter(filter.copy(group = null, favorites = false)) }, { Text("All music") })
            FilterChip(filter.favorites, { onFilter(filter.copy(favorites = !filter.favorites)) }, { Text("Favourites") },
                leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(16.dp)) })
            shown.filter { it.kind == MusicLabelKind.GROUP }.forEach { g ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    FilterChip(
                        filter.group == g.id, onClick = {},
                        label = {
                            Text(
                                "${g.name} · ${g.fileCount}",
                                Modifier.combinedClickable(
                                    onClick = { onFilter(filter.copy(group = if (filter.group == g.id) null else g.id)) },
                                    onLongClick = { menu = true },
                                ),
                            )
                        },
                    )
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Rename") }, { menu = false; naming = MusicLabelKind.GROUP to g })
                        DropdownMenuItem({ Text("Hide") }, { menu = false; onHide(g, true) })
                        DropdownMenuItem({ Text("Delete group (keeps its scores)") }, { menu = false; onDelete(g) })
                    }
                }
            }
            AssistChip(onClick = { naming = MusicLabelKind.GROUP to null }, label = { Text("New group") },
                leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            for (kind in listOf(MusicLabelKind.COMPOSER, MusicLabelKind.INSTRUMENT, MusicLabelKind.GENRE)) {
                val options = shown.filter { it.kind == kind }
                val chosen = filter.chosen(kind)
                var open by remember { mutableStateOf(false) }
                Box {
                    val names = options.filter { it.id in chosen }.joinToString(", ") { it.name }
                    FilterChip(
                        chosen.isNotEmpty(), { open = true },
                        { Text(if (names.isEmpty()) kind.title() else names, maxLines = 1) },
                        trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp)) },
                    )
                    DropdownMenu(open, { open = false }) {
                        if (options.isEmpty()) {
                            DropdownMenuItem({ Text("None yet. Select scores, then Music details…", color = Sw.TextDim) }, {}, enabled = false)
                        }
                        options.forEach { o ->
                            DropdownMenuItem(
                                text = { Text("${o.name} · ${o.fileCount}") },
                                trailingIcon = { if (o.id in chosen) Icon(Icons.Rounded.Check, null, tint = Sw.Accent) },
                                onClick = { onFilter(filter.choosing(kind, if (o.id in chosen) chosen - o.id else chosen + o.id)) },
                            )
                        }
                        if (chosen.isNotEmpty()) DropdownMenuItem({ Text("Clear") }, { open = false; onFilter(filter.choosing(kind, emptySet())) })
                    }
                }
            }
            IconButton(onClick = { managing = true }) { Icon(Icons.Rounded.Tune, "Manage groups, composers, instruments and genres", tint = Sw.TextDim) }
        }
    }
    naming?.let { (kind, label) ->
        NameDialog(
            title = if (label == null) "New ${kind.title().lowercase()}" else "Rename ${kind.title().lowercase()}",
            initial = label?.name.orEmpty(),
            onDone = { name -> naming = null; if (label == null) onCreate(kind, name) else onRename(label, name) },
            onDismiss = { naming = null },
        )
    }
    if (managing) {
        ManageMusicLabelsDialog(labels, onRename = { l -> managing = false; naming = l.kind to l }, onHide = onHide, onDelete = onDelete,
            onDismiss = { managing = false })
    }
}

/** Every group, composer, instrument and genre, with rename, hide/show and delete: the advanced options, kept out of the way. */
@Composable
private fun ManageMusicLabelsDialog(
    labels: List<MusicLabel>,
    onRename: (MusicLabel) -> Unit,
    onHide: (MusicLabel, Boolean) -> Unit,
    onDelete: (MusicLabel) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sw.Sidebar,
        title = { Text("Groups, composers, instruments and genres") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Deleting one never deletes scores. Hidden ones stay on their scores but aren't offered in the library.",
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                for (kind in MusicLabelKind.entries) {
                    Text(kind.title() + "s", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    val ofKind = labels.filter { it.kind == kind }
                    if (ofKind.isEmpty()) Text("None yet", color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
                    ofKind.forEach { l ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.name} · ${l.fileCount}", Modifier.weight(1f), color = if (l.hidden) Sw.TextDim else Sw.Text)
                            TextButton({ onRename(l) }) { Text("Rename") }
                            TextButton({ onHide(l, !l.hidden) }) { Text(if (l.hidden) "Show" else "Hide") }
                            TextButton({ onDelete(l) }) { Text("Delete") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sw.Sidebar,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text("Name") }) },
        confirmButton = { TextButton({ onDone(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/**
 * Groups, composers, instruments and genres for the selected scores (#68). A box is ticked when every selected score has that
 * label and half-filled when some do; tapping adds it to all or removes it from all. Each section can make a new one,
 * which is added to the selected scores straight away. Nothing here is required.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MusicDetailsSheet(
    count: Int,
    labels: List<MusicLabel>,
    /** How many of the selected scores carry each label id. */
    carried: Map<Long, Int>,
    onToggle: (MusicLabel, Boolean) -> Unit,
    onCreate: (MusicLabelKind, String) -> Unit,
    onDismiss: () -> Unit,
    /** How a single score was converted (#120), above the labels. */
    conversion: @Composable () -> Unit = {},
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Sw.Sidebar) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(if (count == 1) "Music details" else "Music details for $count scores", style = MaterialTheme.typography.titleLarge)
            Text("Optional. A score can be in many groups and have several composers, instruments and genres. Search finds it by any of them.",
                style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
            conversion()
            for (kind in MusicLabelKind.entries) {
                Text(kind.title() + "s", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                labels.filter { it.kind == kind && (!it.hidden || (carried[it.id] ?: 0) > 0) }.forEach { l ->
                    val n = carried[l.id] ?: 0
                    val state = when { n == 0 -> ToggleableState.Off; n >= count -> ToggleableState.On; else -> ToggleableState.Indeterminate }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TriStateCheckbox(state, onClick = { onToggle(l, state != ToggleableState.On) })
                        Text(l.name, Modifier.weight(1f))
                    }
                }
                var adding by remember { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(adding, { adding = it.take(40) }, Modifier.weight(1f), singleLine = true,
                        label = { Text("New ${kind.title().lowercase()}") })
                    TextButton({ onCreate(kind, adding); adding = "" }, enabled = adding.isNotBlank()) { Text("Add") }
                }
                if (kind == MusicLabelKind.INSTRUMENT) {
                    val existing = labels.filter { it.kind == kind }.map { it.name.lowercase() }.toSet()
                    val suggestions = MusicLabelDefaults.INSTRUMENT_SUGGESTIONS.filter { it.lowercase() !in existing }
                    if (suggestions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        suggestions.forEach { s -> AssistChip(onClick = { onCreate(kind, s) }, label = { Text(s) }) }
                    }
                }
            }
            TextButton(onDismiss, Modifier.align(Alignment.End).padding(vertical = 8.dp)) { Text("Done") }
        }
    }
}
