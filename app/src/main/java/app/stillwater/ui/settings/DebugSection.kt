package app.stillwater.ui.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel

@Composable
fun ColumnScope.DebugSection() {
    val debug = appContainer().debugSettings
    val enabled by debug.enabled.collectAsStateWithLifecycle()
    SectionLabel("Troubleshooting", Modifier.padding(top = 12.dp))
    SettingsCard {
        ToggleRow(
            "Debug mode",
            "Show extra details for troubleshooting, such as Browser details in the assistant's browser menu.",
            enabled,
        ) { debug.setEnabled(it) }
    }
}
