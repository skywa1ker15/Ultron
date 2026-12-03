package com.ultron.capture.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object UltronColors {
    /** Set by [UltronTheme]; the whole tree is re-keyed when it changes. */
    @Volatile var light: Boolean = false
    @Volatile var accent: String = "RED"

    val Black get() = if (light) Color(0xFFF5F5F7) else Color(0xFF050506)
    val Surface get() = if (light) Color(0xFFFFFFFF) else Color(0xFF0E0E11)
    val SurfaceHigh get() = if (light) Color(0xFFEDEDF1) else Color(0xFF17171C)
    val SurfaceHighest get() = if (light) Color(0xFFE2E2E8) else Color(0xFF212128)
    val Red get() = when (accent) { "SILVER" -> if (light) Color(0xFF4A4D55) else Color(0xFFC9CDD2); "BLUE" -> Color(0xFF3E7BD9); else -> Color(0xFFD7192A) }
    val RedBright get() = when (accent) { "SILVER" -> if (light) Color(0xFF2C2E33) else Color(0xFFE6E8EB); "BLUE" -> Color(0xFF6FA2F0); else -> Color(0xFFFF3B4B) }
    val RedDeep get() = when (accent) { "SILVER" -> Color(0xFF3A3D44); "BLUE" -> Color(0xFF173A73); else -> Color(0xFF7A0A14) }
    val RedGlow get() = Red.copy(alpha = 0.33f)
    val OnAccent get() = if (accent == "SILVER" && !light) Color(0xFF050506) else Color.White
    val Silver get() = if (light) Color(0xFF55585F) else Color(0xFFC9CDD2)
    val SilverDim get() = if (light) Color(0xFF6B6F77) else Color(0xFF8A8E96)
    val Steel get() = if (light) Color(0xFFB4B7BE) else Color(0xFF4A4D55)
    val Text get() = if (light) Color(0xFF111114) else Color(0xFFECEDEF)
    val TextMuted get() = if (light) Color(0xFF5C5F66) else Color(0xFF9A9DA4)
    val Success get() = if (light) Color(0xFF2E8B63) else Color(0xFF5FB98A)
    val Warning get() = if (light) Color(0xFFB07A18) else Color(0xFFE0A84A)
    val GlassFill get() = if (light) Color(0xB3FFFFFF) else Color(0x14FFFFFF)
    val GlassBorder get() = Brush.linearGradient(listOf(RedBright.copy(alpha = 0.4f), Silver.copy(alpha = 0.13f), Color.White.copy(alpha = 0.07f)))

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

private fun scheme(): androidx.compose.material3.ColorScheme {
    val c = UltronColors
    val dark = !c.light
    val err = if (dark) Color(0xFFFF6B6B) else Color(0xFFB3261E)
    val outlineV = if (dark) Color(0xFF2A2A31) else Color(0xFFD0D0D8)
    val low = if (dark) Color(0xFF0A0A0C) else Color(0xFFFAFAFC)
    return if (dark) darkColorScheme(
        primary = c.Red, onPrimary = c.OnAccent, primaryContainer = c.RedDeep, onPrimaryContainer = Color(0xFFFFDADB),
        secondary = c.Silver, onSecondary = c.Black, secondaryContainer = c.SurfaceHighest, onSecondaryContainer = c.Text,
        tertiary = c.RedBright, background = c.Black, onBackground = c.Text, surface = c.Surface, onSurface = c.Text,
        surfaceVariant = c.SurfaceHigh, onSurfaceVariant = c.TextMuted, surfaceContainer = c.Surface, surfaceContainerHigh = c.SurfaceHigh,
        surfaceContainerHighest = c.SurfaceHighest, surfaceContainerLow = low, surfaceContainerLowest = c.Black,
        outline = c.Steel, outlineVariant = outlineV, error = err,
    ) else lightColorScheme(
        primary = c.Red, onPrimary = c.OnAccent, primaryContainer = Color(0xFFFFDADB), onPrimaryContainer = c.RedDeep,
        secondary = c.Silver, onSecondary = Color.White, secondaryContainer = c.SurfaceHighest, onSecondaryContainer = c.Text,
        tertiary = c.RedBright, background = c.Black, onBackground = c.Text, surface = c.Surface, onSurface = c.Text,
        surfaceVariant = c.SurfaceHigh, onSurfaceVariant = c.TextMuted, surfaceContainer = c.Surface, surfaceContainerHigh = c.SurfaceHigh,
        surfaceContainerHighest = c.SurfaceHighest, surfaceContainerLow = low, surfaceContainerLowest = c.Black,
        outline = c.Steel, outlineVariant = outlineV, error = err,
    )
}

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
fun UltronTheme(theme: String = "SYSTEM", accent: String = "RED", motion: String = "SYSTEM", content: @Composable () -> Unit) {
    val light = when (theme) { "LIGHT" -> true; "DARK" -> false; else -> !androidx.compose.foundation.isSystemInDarkTheme() }
    // Colours are read through getters, so the whole tree is re-keyed when they change.
    UltronColors.light = light; UltronColors.accent = accent
    val reduced = when (motion) { "REDUCED" -> true; "FULL" -> false; else -> systemReducedMotion() }
    androidx.compose.runtime.key(light, accent) {
        androidx.compose.runtime.CompositionLocalProvider(LocalReducedMotion provides reduced) {
            MaterialTheme(colorScheme = scheme(), typography = typography, content = content)
        }
    }
}

/** True when motion should be minimal (user setting or the system "remove animations" preference). */
val LocalReducedMotion = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
private fun systemReducedMotion(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember {
        runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}
