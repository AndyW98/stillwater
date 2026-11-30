package app.stillwater.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionTree
import java.text.DateFormat
import java.util.Date

/**
 * "Original ▾" in the reader's top bar: the version tree, indented by parent; versions that can't be shown are greyed.
 * A PDF version needs every ancestor's ink ([needsAncestors]); a note's version holds its whole text, so only itself.
 */
@Composable
fun VersionPicker(
    versions: List<VersionNode>, selected: VersionNode?, needsAncestors: Boolean = true, enabled: Boolean = true,
    onSelect: (VersionNode?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) {
            Text(
                selected?.let(::versionTitle) ?: "Original", maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
            Icon(Icons.Rounded.ArrowDropDown, "Choose a version")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Entry("Original", "As it was added", depth = 0, checked = selected == null, enabled = true) {
                open = false; onSelect(null)
            }
            for ((node, depth) in VersionTree.indented(versions)) {
                val drawable = if (needsAncestors) VersionTree.chain(node, versions) != null else node.available
                val detail = when {
                    drawable -> "${node.device} · ${formatTime(node.createdAt)}"
                    needsAncestors -> "Needs " + (VersionTree.blocker(node, versions)?.device ?: "another device")
                    else -> "Needs ${node.device}"
                }
                Entry(versionTitle(node), detail, depth + 1, checked = selected?.id == node.id, enabled = drawable) {
                    open = false; onSelect(node)
                }
            }
        }
    }
}

@Composable
private fun Entry(title: String, detail: String, depth: Int, checked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        enabled = enabled,
        leadingIcon = { if (checked) Icon(Icons.Rounded.Check, "Selected", Modifier.size(18.dp)) else Box(Modifier.size(18.dp)) },
        text = {
            Column(Modifier.padding(start = (16 * depth).dp)) {
                Text(title, color = if (enabled) Sw.Text else Sw.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, color = if (enabled) Sw.TextDim else Sw.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        },
        onClick = onClick,
    )
}

/** A version's name, or when it was made for an unnamed one. */
internal fun versionTitle(node: VersionNode): String = node.name ?: "Unnamed · ${formatTime(node.createdAt)}"

private fun formatTime(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))
