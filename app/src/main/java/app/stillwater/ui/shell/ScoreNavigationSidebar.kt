package app.stillwater.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.stillwater.ui.theme.Sw

/** Overlays the reader so toggling navigation leaves the page viewport and its composition in place. */
@Composable
internal fun BoxScope.ScoreNavigationSidebar(handleSystemBack: Boolean, rail: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = handleSystemBack && expanded) { expanded = false }
    Row(Modifier.align(Alignment.BottomStart).fillMaxHeight(), verticalAlignment = Alignment.Bottom) {
        if (expanded) {
            // Taps between rail items should not turn or edit the page behind them.
            Box(Modifier.pointerInput(Unit) { detectTapGestures {} }) { rail() }
        }
        val label = if (expanded) "Close navigation sidebar" else "Open navigation sidebar"
        val pointsLeft = expanded == (LocalLayoutDirection.current == LayoutDirection.Ltr)
        Box(
            Modifier.padding(bottom = 4.dp).size(48.dp).clickable(role = Role.Button) { expanded = !expanded },
            contentAlignment = Alignment.CenterStart,
        ) {
            Surface(
                shape = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp),
                border = BorderStroke(1.dp, Sw.Hairline),
                color = Sw.Card,
                contentColor = Sw.Text,
            ) {
                Icon(
                    if (pointsLeft) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                    label,
                    Modifier.padding(horizontal = 3.dp, vertical = 8.dp).size(18.dp),
                )
            }
        }
    }
}
