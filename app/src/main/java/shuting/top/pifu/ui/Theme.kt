package shuting.top.pifu.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * v0.1.2: bright, airy, luminous LiquidGlass palette.
 *  - Backdrop is sunlit warm ivory-gold dunes / soft morning sky (never murky).
 *  - Text is crisp dark charcoal / espresso for high contrast on frosted white glass.
 */
/** v0.1.2 layout tokens — one consistent rhythm across all 4 tabs + AccountSheet. */
object Space {
    /** Outer horizontal padding for every scrollable tab. */
    val OuterH: Dp = 16.dp
    /** Vertical gap between glass cards. */
    val CardGap: Dp = 13.dp
    /** Glass card corner radius. */
    val CardRadius: Dp = 22.dp
    /** Glass card internal padding. */
    val CardPad: Dp = 16.dp
    /** Inner chips / rows / buttons radius. */
    val InnerRadius: Dp = 16.dp
    /** Bottom padding so the last card clears the floating capsule dock. */
    val BottomPad: Dp = 116.dp
}

object P {
    val Ink = Color(0xFF1E2430)
    val InkDim = Color(0xFF4A5568)
    val InkFaint = Color(0xFF64748B)
    val Aqua = Color(0xFF0A7FD6)
    val Sky = Color(0xFF1E9BFF)
    val Violet = Color(0xFF6B4EE6)
    val Peach = Color(0xFFD9732B)
    val Gold = Color(0xFFB97F12)
    val Success = Color(0xFF12875A)
    val Warn = Color(0xFFB26A00)
    val Danger = Color(0xFFD1435B)
    val Rose = Color(0xFFFF6B8B)
    val RoseDeep = Color(0xFFD94A6B)

    val GlassFill = Color(0x66FFFFFF)
    val GlassFillSoft = Color(0x4DFFFFFF)
    val GlassFillStrong = Color(0x8CFFFFFF)
    val GlassBorder = Color(0xB3FFFFFF)
    val GlassHighlight = Color(0xF2FFFFFF)
    val PanelSolid = Color(0xF5FFFDF9)
}

object T {
    val Title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = P.Ink, letterSpacing = 0.2.sp)
    val PageTitle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = P.Ink)
    val CardTitle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = P.Ink)
    val Body = TextStyle(fontSize = 13.5.sp, color = P.InkDim, lineHeight = 20.sp)
    val Caption = TextStyle(fontSize = 12.sp, color = P.InkFaint, lineHeight = 17.sp)
    val Tiny = TextStyle(fontSize = 11.sp, color = P.InkFaint, lineHeight = 15.sp)
    val Button = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = P.Ink)
    val Mono = TextStyle(fontSize = 11.sp, color = P.InkDim, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
}

private val scheme = lightColorScheme(
    primary = P.Aqua,
    secondary = P.Violet,
    tertiary = P.Peach,
    background = Color(0xFFFFF8EC),
    surface = Color(0xFFFFFDF8),
    onPrimary = Color.White,
    onBackground = P.Ink,
    onSurface = P.Ink,
    error = P.Danger,
)

private val typography = Typography(
    bodyLarge = TextStyle(fontSize = 14.sp, color = P.Ink),
    bodyMedium = TextStyle(fontSize = 13.sp, color = P.InkDim),
    bodySmall = TextStyle(fontSize = 11.5.sp, color = P.InkFaint),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = P.Ink),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P.Ink),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.Ink),
)

@Composable
fun PifuTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
