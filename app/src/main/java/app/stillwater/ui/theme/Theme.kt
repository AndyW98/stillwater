package app.stillwater.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Layered dark surfaces, darkest at the edge of the app and lighter toward content:
 * rail < sidebar < content < card < elevated. Depth comes from these steps, not shadows.
 */
object Sw {
    val Rail = Color(0xFF0F1115)
    val Sidebar = Color(0xFF16191E)
    val Content = Color(0xFF1C1F25)
    val Card = Color(0xFF242830)
    val CardHigh = Color(0xFF2C313A)
    val Elevated = Color(0xFF333945)
    val Hairline = Color(0xFF2A2F37)

    val Text = Color(0xFFE9EBEF)
    val TextDim = Color(0xFFA6ADB9)
    val TextMuted = Color(0xFF6F7785)

    /** "Still water" teal: the only saturated colour in the shell. */
    val Accent = Color(0xFF52D6C6)
    val AccentDeep = Color(0xFF0C3B37)
    val OnAccent = Color(0xFF04211E)

    val Online = Color(0xFF43C07A)
    val Offline = Color(0xFF5D6472)
    val Danger = Color(0xFFF2716F)
    val Warning = Color(0xFFF0B85A)
}

private val scheme = darkColorScheme(
    primary = Sw.Accent,
    onPrimary = Sw.OnAccent,
    primaryContainer = Sw.AccentDeep,
    onPrimaryContainer = Sw.Accent,
    secondary = Sw.TextDim,
    onSecondary = Sw.Rail,
    secondaryContainer = Sw.Elevated,
    onSecondaryContainer = Sw.Text,
    tertiary = Sw.Warning,
    background = Sw.Content,
    onBackground = Sw.Text,
    surface = Sw.Content,
    onSurface = Sw.Text,
    surfaceVariant = Sw.Card,
    onSurfaceVariant = Sw.TextDim,
    surfaceContainerLowest = Sw.Rail,
    surfaceContainerLow = Sw.Sidebar,
    surfaceContainer = Sw.Card,
    surfaceContainerHigh = Sw.CardHigh,
    surfaceContainerHighest = Sw.Elevated,
    surfaceBright = Sw.Elevated,
    surfaceDim = Sw.Rail,
    inverseSurface = Sw.Text,
    inverseOnSurface = Sw.Rail,
    outline = Sw.TextMuted,
    outlineVariant = Sw.Hairline,
    error = Sw.Danger,
    onError = Sw.Rail,
    scrim = Color(0xCC000000),
)

private val base = Typography()
private val typography = Typography(
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = (-0.2).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 15.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp),
    bodySmall = base.bodySmall.copy(fontSize = 12.sp),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun StillwaterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
}
