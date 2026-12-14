package app.gatolana.mobile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Exact Gatolana Sunlit minimal-light color palette (MASTER_PLAN.md Amendment v1.1).
 */
object SunlitPalette {
    val Canvas = Color(0xFFF5F7FB)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSubtle = Color(0xFFF8FAFC)
    val TextPrimary = Color(0xFF111827)
    val TextSecondary = Color(0xFF64748B)
    val Action = Color(0xFF2457E6)
    val ActionSoft = Color(0xFFEEF3FE)
    val Positive = Color(0xFF087F5B)
    val PositiveSoft = Color(0xFFECFDF5)
    val Warning = Color(0xFFA16207)
    val WarningSoft = Color(0xFFFEF9C3)
    val Critical = Color(0xFFC62828)
    val CriticalSoft = Color(0xFFFEF2F2)
    val Border = Color(0xFFE2E8F0)
    val BorderStrong = Color(0xFFCBD5E1)
    val OnAction = Color(0xFFFFFFFF)
    val OnPositive = Color(0xFFFFFFFF)
    val OnCritical = Color(0xFFFFFFFF)
}

@Immutable
data class SunlitExtendedColors(
    val canvas: Color = SunlitPalette.Canvas,
    val surface: Color = SunlitPalette.Surface,
    val surfaceSubtle: Color = SunlitPalette.SurfaceSubtle,
    val textPrimary: Color = SunlitPalette.TextPrimary,
    val textSecondary: Color = SunlitPalette.TextSecondary,
    val action: Color = SunlitPalette.Action,
    val actionSoft: Color = SunlitPalette.ActionSoft,
    val positive: Color = SunlitPalette.Positive,
    val positiveSoft: Color = SunlitPalette.PositiveSoft,
    val warning: Color = SunlitPalette.Warning,
    val warningSoft: Color = SunlitPalette.WarningSoft,
    val critical: Color = SunlitPalette.Critical,
    val criticalSoft: Color = SunlitPalette.CriticalSoft,
    val border: Color = SunlitPalette.Border,
    val borderStrong: Color = SunlitPalette.BorderStrong,
)

val LocalSunlitColors = staticCompositionLocalOf { SunlitExtendedColors() }

private val SunlitLightColorScheme = lightColorScheme(
    primary = SunlitPalette.Action,
    onPrimary = SunlitPalette.OnAction,
    primaryContainer = SunlitPalette.ActionSoft,
    onPrimaryContainer = SunlitPalette.Action,
    secondary = SunlitPalette.Positive,
    onSecondary = SunlitPalette.OnPositive,
    secondaryContainer = SunlitPalette.PositiveSoft,
    onSecondaryContainer = SunlitPalette.Positive,
    tertiary = SunlitPalette.Warning,
    onTertiary = Color.White,
    tertiaryContainer = SunlitPalette.WarningSoft,
    onTertiaryContainer = SunlitPalette.Warning,
    error = SunlitPalette.Critical,
    onError = SunlitPalette.OnCritical,
    errorContainer = SunlitPalette.CriticalSoft,
    onErrorContainer = SunlitPalette.Critical,
    background = SunlitPalette.Canvas,
    onBackground = SunlitPalette.TextPrimary,
    surface = SunlitPalette.Surface,
    onSurface = SunlitPalette.TextPrimary,
    surfaceVariant = SunlitPalette.SurfaceSubtle,
    onSurfaceVariant = SunlitPalette.TextSecondary,
    surfaceContainerLowest = SunlitPalette.Surface,
    surfaceContainerLow = SunlitPalette.Surface,
    surfaceContainer = SunlitPalette.SurfaceSubtle,
    surfaceContainerHigh = SunlitPalette.Canvas,
    surfaceContainerHighest = SunlitPalette.Border,
    outline = SunlitPalette.Border,
    outlineVariant = SunlitPalette.Border,
)

val SunlitTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        color = SunlitPalette.TextPrimary,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
        color = SunlitPalette.TextPrimary,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = SunlitPalette.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = SunlitPalette.TextPrimary,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = SunlitPalette.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        color = SunlitPalette.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = SunlitPalette.TextPrimary,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = SunlitPalette.TextSecondary,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = SunlitPalette.TextPrimary,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
        color = SunlitPalette.TextPrimary,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp,
        color = SunlitPalette.TextSecondary,
    ),
)

val SunlitMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    color = SunlitPalette.TextPrimary,
)

val SunlitShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

object SunlitThemeTokens {
    val colors: SunlitExtendedColors
        @Composable
        get() = LocalSunlitColors.current
}

/**
 * Gatolana's minimal-light Material 3 Compose theme.
 * Intentionally avoids dynamic dark overrides so financial risk states and badges remain
 * consistent and legible in daylight on Solana Seeker and Android devices.
 */
@Composable
fun SunlitTheme(
    content: @Composable () -> Unit,
) {
    val extendedColors = SunlitExtendedColors()
    CompositionLocalProvider(LocalSunlitColors provides extendedColors) {
        MaterialTheme(
            colorScheme = SunlitLightColorScheme,
            typography = SunlitTypography,
            shapes = SunlitShapes,
            content = content,
        )
    }
}
