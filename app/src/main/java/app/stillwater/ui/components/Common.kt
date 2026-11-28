package app.stillwater.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stillwater.source.SourceEntry
import app.stillwater.source.SourceId
import app.stillwater.ui.theme.Sw
import java.util.Locale

fun formatDuration(ms: Long?): String? {
    if (ms == null || ms <= 0) return null
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

fun formatBytes(bytes: Long?): String? {
    if (bytes == null || bytes <= 0) return null
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.ROOT, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}

private val avatarPalette = listOf(
    Color(0xFF3B6E8F), Color(0xFF6A4C93), Color(0xFF8F5B3B), Color(0xFF3B8F6E),
    Color(0xFF8F3B5B), Color(0xFF5B6E3B), Color(0xFF3B4C8F),
)

fun initialsOf(name: String): String =
    name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }

/** Rounded-square source avatar; morphs from circle to squircle when selected. */
@Composable
fun SourceAvatar(entry: SourceEntry, selected: Boolean, size: Dp = 48.dp) {
    val corner by animateDpAsState(if (selected) size * 0.32f else size / 2, label = "corner")
    val bg = when {
        entry.id == SourceId.ThisDevice && selected -> Sw.Accent
        entry.id == SourceId.ThisDevice -> Sw.Card
        else -> avatarPalette[(entry.name.hashCode() and 0x7fffffff) % avatarPalette.size]
    }
    Box(Modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(corner)).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.id == SourceId.ThisDevice) {
                Icon(
                    Icons.Rounded.PhoneAndroid, contentDescription = null,
                    tint = if (selected) Sw.OnAccent else Sw.Text, modifier = Modifier.size(size * 0.5f),
                )
            } else {
                Text(
                    initialsOf(entry.name), color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.34f).sp,
                )
            }
        }
        entry.online?.let { online ->
            StatusDot(online, Modifier.align(Alignment.BottomEnd), ring = Sw.Rail)
        }
    }
}

@Composable
fun StatusDot(online: Boolean, modifier: Modifier = Modifier, ring: Color = Sw.Sidebar, size: Dp = 14.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(ring)
            .padding(3.dp)
            .clip(CircleShape)
            .background(if (online) Sw.Online else Sw.Offline),
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Sw.TextMuted,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(22.dp)).background(Sw.Card)
                .border(1.dp, Sw.Hairline, RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Sw.Accent, modifier = Modifier.size(34.dp)) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 20.dp))
        Text(
            body, style = MaterialTheme.typography.bodyMedium, color = Sw.TextDim,
            modifier = Modifier.padding(top = 6.dp, bottom = 20.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        action()
    }
}
