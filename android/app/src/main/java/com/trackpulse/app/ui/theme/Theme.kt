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

// Refined light scheme: tonal surface steps give cards / sheets / dialogs
// real elevation hierarchy instead of flat white-on-grey.
private val LightScheme = lightColorScheme(
    primary = TrackGreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEEDD),
    onPrimaryContainer = Color(0xFF062E22),
    secondary = TrackAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8E7FD),
    onSecondaryContainer = Color(0xFF0B1B33),
    tertiary = Color(0xFF0E7490),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC4ECF5),
    onTertiaryContainer = Color(0xFF07333D),
    background = Color(0xFFF2F4F6),
    onBackground = Color(0xFF171C1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF171C1A),
    surfaceVariant = Color(0xFFE7EDF1),
    onSurfaceVariant = Color(0xFF414947),
    surfaceDim = Color(0xFFD9DFE4),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FA),
    surfaceContainer = Color(0xFFEFF3F6),
    surfaceContainerHigh = Color(0xFFE7ECEF),
    surfaceContainerHighest = Color(0xFFDDE4E9),
    surfaceTint = TrackGreenDark,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFFA7B3AD),
    outlineVariant = Color(0xFFD9E0DB)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = TrackDark,
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFD3F2E4),
    secondary = Color(0xFF93C5FD),
    onSecondary = Color(0xFF0B1B33),
    secondaryContainer = Color(0xFF1E3A5F),
    onSecondaryContainer = Color(0xFFD8E7FD),
    tertiary = Color(0xFF67E8F9),
    onTertiary = Color(0xFF07333D),
    tertiaryContainer = Color(0xFF155E75),
    onTertiaryContainer = Color(0xFFC4ECF5),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE6EDE9),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFE6EDE9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFB9C6C0),
    surfaceDim = Color(0xFF060D16),
    surfaceBright = Color(0xFF2A3A4D),
    surfaceContainerLowest = Color(0xFF070E18),
    surfaceContainerLow = Color(0xFF0B1220),
    surfaceContainer = Color(0xFF16202F),
    surfaceContainerHigh = Color(0xFF1C2A3C),
    surfaceContainerHighest = Color(0xFF243448),
    surfaceTint = Color(0xFF4ADE80),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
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
    onSecondaryContainer = Color(0xFFD8F2FF),
    tertiary = Color(0xFF5EEAD4),
    onTertiary = Color(0xFF06302A),
    tertiaryContainer = Color(0xFF134E4A),
    onTertiaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF041827),
    onBackground = Color(0xFFE0F2F8),
    surface = Color(0xFF062033),
    onSurface = Color(0xFFE0F2F8),
    surfaceVariant = Color(0xFF0C2E44),
    onSurfaceVariant = Color(0xFFA8C4D2),
    surfaceDim = Color(0xFF02101B),
    surfaceBright = Color(0xFF12364D),
    surfaceContainerLowest = Color(0xFF02101B),
    surfaceContainerLow = Color(0xFF041827),
    surfaceContainer = Color(0xFF0A2A3F),
    surfaceContainerHigh = Color(0xFF0F3349),
    surfaceContainerHighest = Color(0xFF164058),
    surfaceTint = Color(0xFF22D3EE),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF2A4A5E),
    outlineVariant = Color(0xFF16303F)
)

private val TrackShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val TrackTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.25).sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.25).sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp)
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
