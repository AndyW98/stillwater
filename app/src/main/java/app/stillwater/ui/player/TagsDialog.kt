package app.stillwater.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.stillwater.ui.theme.Sw

/** Pick existing tags or type new ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsDialog(all: List<String>, current: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var chosen by remember { mutableStateOf(current.map { it.lowercase() }.toSet()) }
    var extra by remember { mutableStateOf(listOf<String>()) }
    var text by remember { mutableStateOf("") }
    val options = (all + extra).distinctBy { it.lowercase() }

    fun addTyped() {
        val t = text.trim()
        if (t.isNotEmpty()) { extra = extra + t; chosen = chosen + t.lowercase(); text = "" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (options.isEmpty()) Text("No tags yet. Type one below.", color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { t ->
                        val on = t.lowercase() in chosen
                        FilterChip(on, { chosen = if (on) chosen - t.lowercase() else chosen + t.lowercase() }, { Text("#$t") })
                    }
                }
                OutlinedTextField(
                    text, { text = it }, singleLine = true, label = { Text("New tag") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addTyped() }),
                    shape = MaterialTheme.shapes.medium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { addTyped(); onSave(options.filter { it.lowercase() in chosen } + listOfNotNull(text.trim().takeIf { it.isNotEmpty() })) }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Sw.Sidebar,
    )
}
