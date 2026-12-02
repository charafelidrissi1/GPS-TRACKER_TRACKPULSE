package com.trackpulse.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TrackGreen = Color(0xFF0E9F6E)
private val TrackGreenDark = Color(0xFF0B7A55)
private val TrackDark = Color(0xFF0B2B26)
private val TrackAccent = Color(0xFF1A73E8)

private val LightScheme = lightColorScheme(
    primary = TrackGreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F2E4),
    onPrimaryContainer = Color(0xFF062E22),
    secondary = TrackAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE9FD),
    tertiary = Color(0xFF0E7490),
    background = Color(0xFFF3F4F6),
    onBackground = Color(0xFF171C1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF171C1A),
    surfaceVariant = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFF414947),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    error = Color(0xFFBA1A1A),
    outline = Color(0xFFB9C4BE),
    outlineVariant = Color(0xFFE5E7EB)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = TrackDark,
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFD3F2E4),
    secondary = Color(0xFF93C5FD),
    onSecondary = Color(0xFF0B1B33),
    secondaryContainer = Color(0xFF1E3A5F),
    tertiary = Color(0xFF67E8F9),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFE6EDE9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFB9C6C0),
    surfaceContainerLow = Color(0xFF0B1220),
    surfaceContainer = Color(0xFF16202F),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE6EDE9),
    error = Color(0xFFFFB4AB),
    outline = Color(0xFF3A4753),
    outlineVariant = Color(0xFF26313D)
)

private val OceanScheme = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF062033),
    primaryContainer = Color(0xFF0E3A4D),
    onPrimaryContainer = Color(0xFFCFF9FF),
    secondary = Color(0xFF7DD3FC),
    onSecondary = Color(0xFF062033),
    secondaryContainer = Color(0xFF155E75),
    tertiary = Color(0xFF5EEAD4),
    surface = Color(0xFF062033),
    onSurface = Color(0xFFE0F2F8),
    surfaceVariant = Color(0xFF0C2E44),
    onSurfaceVariant = Color(0xFFA8C4D2),
    surfaceContainerLow = Color(0xFF041827),
    surfaceContainer = Color(0xFF0A2A3F),
    background = Color(0xFF041827),
    onBackground = Color(0xFFE0F2F8),
    error = Color(0xFFFFB4AB),
    outline = Color(0xFF2A4A5E),
    outlineVariant = Color(0xFF16303F)
)

private val TrackShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

private val TrackTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.25).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp)
)

/** App theme: Light / Dark / Ocean, following the server default + in-app override. */
@Composable
fun TrackPulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    ocean: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = when {
            ocean -> OceanScheme
            darkTheme -> DarkScheme
            else -> LightScheme
        },
        shapes = TrackShapes,
        typography = TrackTypography,
        content = content
    )
}
