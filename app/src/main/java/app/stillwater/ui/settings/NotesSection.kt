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

/** Settings → Notes: whether Markdown notes load pictures from the internet (off by default). */
@Composable
fun ColumnScope.NotesSection() {
    val settings = appContainer().noteSettings
    val web by settings.webPictures.collectAsStateWithLifecycle()
    SectionLabel("Notes", Modifier.padding(top = 12.dp))
    SettingsCard {
        ToggleRow(
            "Load web pictures", "Show pictures from the internet in Markdown notes. Off: each note asks first.", web,
            settings::setWebPictures,
        )
    }
}
