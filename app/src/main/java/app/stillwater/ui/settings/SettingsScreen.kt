package app.stillwater.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenStorage: () -> Unit = {}) {
    val c = appContainer()
    val assistantEnabled by c.aiSettings.enabled.collectAsStateWithLifecycle()
    val overview by c.localLibrary.folderOverview().collectAsStateWithLifecycle(null)

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppearanceSection()
                AiSection()
                if (assistantEnabled) PluginsSection()
                PeersSection()
                PlaybackSection()
                NotesSection()
                DownloadsSection()
                LinkDownloaderSection()
                WatchFoldersSection()
                BackupSection()
                AppLockSection()

                SectionLabel("Library storage", Modifier.padding(top = 12.dp))
                SettingsCard {
                    Text("Library folder", style = MaterialTheme.typography.titleSmall)
                    SelectionContainer {
                        Text(c.libraryRoot.absolutePath, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
                    }
                    Text(
                        "App-managed storage on this device. Copied and downloaded files live here, organized by folder; " +
                            "linked files stay where they are. The database index is the source of truth for folders.",
                        style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted,
                    )
                    overview?.let {
                        Text(
                            "${it.total} files · ${it.folders.size} folders",
                            style = MaterialTheme.typography.bodyMedium, color = Sw.TextDim, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    androidx.compose.material3.FilledTonalButton(
                        onClick = onOpenStorage, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(top = 4.dp),
                    ) { Text("Manage storage") }
                }
                DebugSection()
                AboutSection()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = Sw.Card, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}
