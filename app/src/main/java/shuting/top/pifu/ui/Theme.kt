package shuting.top.pifu.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** LiquidGlass palette tuned for a rich dusk-aurora / warm-dune backdrop. */
object P {
    val Ink = Color(0xFFF8F5FF)
    val InkDim = Color(0xD9EDE7FF)
    val InkFaint = Color(0xA6D6CDF5)
    val Aqua = Color(0xFF7FE3FF)
    val Sky = Color(0xFF5AC8FF)
    val Violet = Color(0xFFC7A6FF)
    val Peach = Color(0xFFFFB584)
    val Gold = Color(0xFFFFD98A)
    val Success = Color(0xFF6FF3B0)
    val Warn = Color(0xFFFFD166)
    val Danger = Color(0xFFFF8FA3)
    val Rose = Color(0xFFFF6B8B)
    val RoseDeep = Color(0xFFD94A6B)

    val GlassFill = Color(0x26FFFFFF)
    val GlassFillSoft = Color(0x1AFFFFFF)
    val GlassFillStrong = Color(0x38FFFFFF)
    val GlassBorder = Color(0x47FFFFFF)
    val GlassHighlight = Color(0x99FFFFFF)
    val PanelSolid = Color(0xF21C1638)
}

object T {
    val Title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = P.Ink, letterSpacing = 0.2.sp)
    val PageTitle = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold, color = P.Ink)
    val CardTitle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P.Ink)
    val Body = TextStyle(fontSize = 13.sp, color = P.InkDim, lineHeight = 19.sp)
    val Caption = TextStyle(fontSize = 11.5.sp, color = P.InkFaint, lineHeight = 16.sp)
    val Tiny = TextStyle(fontSize = 10.5.sp, color = P.InkFaint)
    val Button = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = P.Ink)
    val Mono = TextStyle(fontSize = 11.sp, color = P.InkDim, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
}

private val scheme = darkColorScheme(
    primary = P.Aqua,
    secondary = P.Violet,
    tertiary = P.Peach,
    background = Color(0xFF171033),
    surface = Color(0xFF1C1638),
    onPrimary = Color(0xFF0B1220),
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
