package app.stillwater.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.stillwater.ai.models.OpenSourceNotice
import app.stillwater.ai.models.OpenSourceNotices
import app.stillwater.ui.theme.Sw

/** Settings → About → "Open-source licences ›": the on-device engines and the models the app can download. */
@Composable
internal fun OpenSourceLicences() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(if (open) "Open-source licences ⌄" else "Open-source licences ›") }
    if (!open) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Engines built into the app", style = MaterialTheme.typography.titleSmall)
        OpenSourceNotices.engines.forEach { NoticeRow(it) }
        Text("Models you can download", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        OpenSourceNotices.models().forEach { NoticeRow(it) }
    }
}

@Composable
private fun NoticeRow(notice: OpenSourceNotice) {
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().clickable { runCatching { uri.openUri(notice.url) } }.padding(vertical = 2.dp)) {
        Text("${notice.name} · ${notice.licence}", style = MaterialTheme.typography.bodyMedium)
        Text(notice.detail, style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted)
        Text(notice.url, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
    }
}
