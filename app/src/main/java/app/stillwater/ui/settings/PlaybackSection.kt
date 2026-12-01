package app.stillwater.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.playback.HandleSide
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw

@Composable
fun ColumnScope.PlaybackSection() {
    val store = appContainer().playerPrefs
    val p by store.value.collectAsStateWithLifecycle()
    SectionLabel("Playback", Modifier.padding(top = 12.dp))
    SettingsCard {
        ToggleRow("Play next automatically", "When a video ends, continue with the next one in the list.", p.autoplayNext) {
            store.update { s -> s.copy(autoplayNext = it) }
        }
        ToggleRow("Picture-in-picture", "Keep watching in a small window when you leave the app mid-video.", p.pictureInPicture) {
            store.update { s -> s.copy(pictureInPicture = it) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Double-tap to skip", style = MaterialTheme.typography.bodyLarge)
                Text("Double-tap the left or right side of the video.", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
            }
            SingleChoiceSegmentedButtonRow {
                val options = listOf(5, 10, 15, 30)
                options.forEachIndexed { i, s ->
                    SegmentedButton(
                        selected = p.seekSeconds == s, onClick = { store.update { it.copy(seekSeconds = s) } },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    ) { Text("${s}s") }
                }
            }
        }
        Text(
            "Playback speed is in the player's settings (gear) menu and is remembered for the next video.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
        )
    }
}

/** Reader settings: the keys a Bluetooth page-turn pedal or keyboard sends, and a swap for reversed pedals. */
@Composable
fun ColumnScope.PageTurnSection() {
    val store = appContainer().playerPrefs
    val p by store.value.collectAsStateWithLifecycle()
    SectionLabel("Page-turn pedal", Modifier.padding(top = 12.dp))
    SettingsCard {
        Text("A Bluetooth pedal or keyboard turns pages in the PDF reader.", style = MaterialTheme.typography.bodyMedium)
        Text("Next page: Right, Down, Page Down, Space, Enter", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
        Text("Previous page: Left, Up, Page Up", style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
        ToggleRow("Swap directions", "For a pedal mounted the other way round: next and previous trade places.", p.swapPageTurn) {
            store.update { s -> s.copy(swapPageTurn = it) }
        }
    }
}

/** Reader settings: which edge carries the handle that shows the annotation toolbar. */
@Composable
fun ColumnScope.AnnotationToolbarSection() {
    val store = appContainer().playerPrefs
    val p by store.value.collectAsStateWithLifecycle()
    SectionLabel("Annotation toolbar", Modifier.padding(top = 12.dp))
    SettingsCard {
        Text(
            "The drawing tools float over the page and stay hidden until you tap the small handle on the screen edge.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("Annotation toolbar handle", style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow {
            HandleSide.entries.forEachIndexed { i, side ->
                SegmentedButton(
                    selected = p.toolbarHandle == side, onClick = { store.update { it.copy(toolbarHandle = side) } },
                    shape = SegmentedButtonDefaults.itemShape(i, HandleSide.entries.size),
                ) { Text(side.label) }
            }
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
