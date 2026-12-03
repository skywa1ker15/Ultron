package com.ultron.capture.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object UltronColors {
    val Black = Color(0xFF050506)
    val Surface = Color(0xFF0E0E11)
    val SurfaceHigh = Color(0xFF17171C)
    val SurfaceHighest = Color(0xFF212128)
    val Red = Color(0xFFD7192A)
    val RedBright = Color(0xFFFF3B4B)
    val RedDeep = Color(0xFF7A0A14)
    val RedGlow = Color(0x55D7192A)
    val Silver = Color(0xFFC9CDD2)
    val SilverDim = Color(0xFF8A8E96)
    val Steel = Color(0xFF4A4D55)
    val Text = Color(0xFFECEDEF)
    val TextMuted = Color(0xFF9A9DA4)
    val Success = Color(0xFF5FB98A)
    val Warning = Color(0xFFE0A84A)
    val GlassFill = Color(0x14FFFFFF)
    val GlassBorder = Brush.linearGradient(listOf(Color(0x66FF3B4B), Color(0x22C9CDD2), Color(0x11FFFFFF)))

    /** Distinct but on-brand colours for categories in charts and the graph. */
    private val palette = listOf(
        Color(0xFFD7192A), Color(0xFFC9CDD2), Color(0xFFFF6B5A), Color(0xFF7FA7D9), Color(0xFFE0A84A),
        Color(0xFF9C7BD9), Color(0xFF5FB98A), Color(0xFFE36BA8), Color(0xFF4FC1C9), Color(0xFFB0B86A),
        Color(0xFFFF9466), Color(0xFF8E9BB0), Color(0xFFC45B5B), Color(0xFF6AA4A0), Color(0xFF777B84),
    )

    fun forCategory(name: String?): Color {
        if (name == null || name == "Uncategorized") return Steel
        return palette[Math.floorMod(name.lowercase().hashCode(), palette.size)]
    }
}

private val scheme = darkColorScheme(
    primary = UltronColors.Red,
    onPrimary = Color.White,
    primaryContainer = UltronColors.RedDeep,
    onPrimaryContainer = Color(0xFFFFDADB),
    secondary = UltronColors.Silver,
    onSecondary = UltronColors.Black,
    secondaryContainer = UltronColors.SurfaceHighest,
    onSecondaryContainer = UltronColors.Text,
    tertiary = UltronColors.RedBright,
    background = UltronColors.Black,
    onBackground = UltronColors.Text,
    surface = UltronColors.Surface,
    onSurface = UltronColors.Text,
    surfaceVariant = UltronColors.SurfaceHigh,
    onSurfaceVariant = UltronColors.TextMuted,
    surfaceContainer = UltronColors.Surface,
    surfaceContainerHigh = UltronColors.SurfaceHigh,
    surfaceContainerHighest = UltronColors.SurfaceHighest,
    surfaceContainerLow = Color(0xFF0A0A0C),
    surfaceContainerLowest = UltronColors.Black,
    outline = UltronColors.Steel,
    outlineVariant = Color(0xFF2A2A31),
    error = Color(0xFFFF6B6B),
)

private val typography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Light, fontSize = 34.sp, letterSpacing = 6.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 26.sp, letterSpacing = 0.5.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = 0.3.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.2.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.2.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.6.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.8.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 10.sp, letterSpacing = 1.2.sp),
)

@Composable
fun UltronTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
