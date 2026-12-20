package com.hypervi.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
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

object HyperViTokens {
    val SpaceXs = 4.dp
    val SpaceSm = 8.dp
    val CardGap = 12.dp
    val SpaceMd = 16.dp
    val SpaceLg = 24.dp
    val SpaceXl = 32.dp

    val RadiusControl = 12.dp
    val RadiusCard = 20.dp
    val RadiusDock = 28.dp
    val RadiusDockLens = 24.dp
    val RadiusSheet = 28.dp

    val IconSizeSmall = 16.dp
    val IconSize = 20.dp
    val MinTouchTarget = 48.dp
    val DockClearance = 120.dp
}

/**
 * Optical material tokens for Apple Liquid Glass x HyperOS 4 Alive Design.
 * Every glass card, floating dock, and specular rim reads from this semantic layer.
 */
@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val backdropTop: Color,
    val backdropBottom: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassFillElevatedTop: Color,
    val glassFillElevatedBottom: Color,
    val rimHighlight: Color,
    val rimMid: Color,
    val rimBottomRefraction: Color,
    val innerTopGloss: Color,
    val dockFillTop: Color,
    val dockFillBottom: Color,
    val dockLensFillTop: Color,
    val dockLensFillBottom: Color,
    val dockLensRim: Color,
    val primaryGlossTop: Color,
    val primaryGlossBottom: Color,
    val successTint: Color,
    val successOnSurface: Color,
    val successOnSurfaceMuted: Color,
    val successSurfaceTop: Color,
    val successSurfaceBottom: Color,
    val successBorder: Color,
    val dividerColor: Color
)

private val DarkLiquidPalette = LiquidGlassPalette(
    isDark = true,
    backdropTop = Color(0xFF070D1A),
    backdropBottom = Color(0xFF0B1426),
    glassFillTop = Color(0xFFFFFFFF).copy(alpha = 0.11f),
    glassFillBottom = Color(0xFFFFFFFF).copy(alpha = 0.045f),
    glassFillElevatedTop = Color(0xFFFFFFFF).copy(alpha = 0.17f),
    glassFillElevatedBottom = Color(0xFFFFFFFF).copy(alpha = 0.08f),
    rimHighlight = Color(0xFFFFFFFF).copy(alpha = 0.34f),
    rimMid = Color(0xFFFFFFFF).copy(alpha = 0.10f),
    rimBottomRefraction = Color(0xFF7DD3FC).copy(alpha = 0.24f),
    innerTopGloss = Color(0xFFFFFFFF).copy(alpha = 0.20f),
    dockFillTop = Color(0xFF14213A).copy(alpha = 0.94f),
    dockFillBottom = Color(0xFF0C1527).copy(alpha = 0.97f),
    dockLensFillTop = Color(0xFFFFFFFF).copy(alpha = 0.20f),
    dockLensFillBottom = Color(0xFF38BDF8).copy(alpha = 0.14f),
    dockLensRim = Color(0xFFFFFFFF).copy(alpha = 0.36f),
    primaryGlossTop = Color(0xFF2E9BFF),
    primaryGlossBottom = Color(0xFF0A66E6),
    successTint = Color(0xFF34D399),
    successOnSurface = Color(0xFFA7F3D0),
    successOnSurfaceMuted = Color(0xFFD1FAE5),
    successSurfaceTop = Color(0xFF10B981).copy(alpha = 0.20f),
    successSurfaceBottom = Color(0xFF059669).copy(alpha = 0.10f),
    successBorder = Color(0xFF34D399).copy(alpha = 0.45f),
    dividerColor = Color(0xFFFFFFFF).copy(alpha = 0.09f)
)

private val LightLiquidPalette = LiquidGlassPalette(
    isDark = false,
    backdropTop = Color(0xFFF1F5FA),
    backdropBottom = Color(0xFFF8FAFC),
    glassFillTop = Color(0xFFFFFFFF).copy(alpha = 0.88f),
    glassFillBottom = Color(0xFFFFFFFF).copy(alpha = 0.68f),
    glassFillElevatedTop = Color(0xFFFFFFFF).copy(alpha = 0.96f),
    glassFillElevatedBottom = Color(0xFFF1F7FF).copy(alpha = 0.82f),
    rimHighlight = Color(0xFFFFFFFF).copy(alpha = 0.96f),
    rimMid = Color(0xFFCBD5E1).copy(alpha = 0.50f),
    rimBottomRefraction = Color(0xFF93C5FD).copy(alpha = 0.50f),
    innerTopGloss = Color(0xFFFFFFFF).copy(alpha = 0.88f),
    dockFillTop = Color(0xFFFFFFFF).copy(alpha = 0.95f),
    dockFillBottom = Color(0xFFF1F7FF).copy(alpha = 0.98f),
    dockLensFillTop = Color(0xFF0066D6).copy(alpha = 0.14f),
    dockLensFillBottom = Color(0xFF06B6D4).copy(alpha = 0.09f),
    dockLensRim = Color(0xFF0066D6).copy(alpha = 0.24f),
    primaryGlossTop = Color(0xFF1E88FF),
    primaryGlossBottom = Color(0xFF005AD6),
    successTint = Color(0xFF0F766E),
    successOnSurface = Color(0xFF065F46),
    successOnSurfaceMuted = Color(0xFF064E3B),
    successSurfaceTop = Color(0xFFDCFCE7).copy(alpha = 0.88f),
    successSurfaceBottom = Color(0xFFD1FAE5).copy(alpha = 0.72f),
    successBorder = Color(0xFF10B981).copy(alpha = 0.42f),
    dividerColor = Color(0xFF0F172A).copy(alpha = 0.08f)
)

val LocalLiquidPalette = staticCompositionLocalOf { DarkLiquidPalette }

private val DarkColors = darkColorScheme(
    primary = Color(0xFF389BFF),          // HyperOS 4 luminous azure
    onPrimary = Color(0xFFFFFFFF),        // High contrast on glossy primary button
    primaryContainer = Color(0xFF102A4C),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0B1220),
    secondaryContainer = Color(0xFF1C2942),
    onSecondaryContainer = Color(0xFFF1F5F9),
    background = Color(0xFF070D1A),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF0F1A2E),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1B2942),
    onSurfaceVariant = Color(0xFFA8B9D0), // >= 7.6:1 contrast on dark glass
    surfaceContainerLowest = Color(0xFF070D1A),
    surfaceContainerLow = Color(0xFF0D172B),
    surfaceContainer = Color(0xFF132038),
    surfaceContainerHigh = Color(0xFF1C2C49),
    outline = Color(0xFF475C7A),
    outlineVariant = Color(0xFF263854),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF3F161D),
    onErrorContainer = Color(0xFFFECACA)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0066D6),          // >= 5.5:1 with white text
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF0C3678),
    secondary = Color(0xFF334155),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2ECF8),
    onSecondaryContainer = Color(0xFF0F172A),
    background = Color(0xFFF1F5FA),
    onBackground = Color(0xFF0B1220),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE2ECF8),
    onSurfaceVariant = Color(0xFF475569), // >= 7.0:1 on light glass
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F8FE),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE5EEF9),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFD8E4F2),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val HyperViTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun HyperViTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val liquidPalette = if (darkTheme) DarkLiquidPalette else LightLiquidPalette
    CompositionLocalProvider(LocalLiquidPalette provides liquidPalette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = HyperViTypography,
            content = content
        )
    }
}
