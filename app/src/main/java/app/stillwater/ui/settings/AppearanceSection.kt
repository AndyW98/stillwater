package app.stillwater.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.Sw
import app.stillwater.ui.theme.SwPalette

/** Colour theme picker. Applies instantly and is remembered on this device. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.AppearanceSection() {
    val store = appContainer().themeStore
    val current by store.palette.collectAsStateWithLifecycle()

    SectionLabel("Appearance")
    SettingsCard {
        Text("Colour theme", style = MaterialTheme.typography.titleSmall)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            Palettes.all.forEach { p ->
                ThemeSwatch(p, selected = p.id == current.id) { store.select(p.id) }
            }
        }
    }
}

/** A miniature of the app shell drawn in the palette's own colours. */
@Composable
private fun ThemeSwatch(p: SwPalette, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(132.dp)
            .clip(shape)
            .border(2.dp, if (selected) Sw.Accent else Sw.Hairline, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = "${p.name} theme" },
    ) {
        Row(Modifier.fillMaxWidth().height(72.dp)) {
            Column(
                Modifier.width(22.dp).fillMaxHeight().background(p.rail).padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(p.accent))
                Box(Modifier.size(12.dp).clip(CircleShape).background(p.elevated))
            }
            Column(Modifier.width(30.dp).fillMaxHeight().background(p.sidebar).padding(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(p.elevated))
                Box(Modifier.fillMaxWidth(0.7f).height(5.dp).clip(CircleShape).background(p.hairline))
                Box(Modifier.fillMaxWidth(0.8f).height(5.dp).clip(CircleShape).background(p.hairline))
            }
            Column(Modifier.weight(1f).fillMaxHeight().background(p.content).padding(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(3.dp)).background(p.card))
                    Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(3.dp)).background(p.card))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.align(Alignment.End).width(26.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(p.accent))
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Sw.Card).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(p.name, style = MaterialTheme.typography.labelMedium, color = Sw.Text, modifier = Modifier.weight(1f), maxLines = 1)
            if (selected) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(Sw.Accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = Sw.OnAccent, modifier = Modifier.size(13.dp))
                }
            }
        }
    }
}
