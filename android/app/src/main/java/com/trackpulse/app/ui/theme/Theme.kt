package com.trackpulse.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val TrackGreen = Color(0xFF0E9F6E)
private val TrackDark = Color(0xFF0B2B26)
private val TrackAccent = Color(0xFF1A73E8)

private val LightScheme = lightColorScheme(
    primary = TrackGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F2E4),
    secondary = TrackAccent,
    surface = Color.White,
    background = Color(0xFFF4F6F5)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = TrackDark,
    primaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF93C5FD),
    surface = Color(0xFF111827),
    background = Color(0xFF0B1220)
)

@Composable
fun TrackPulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content
    )
}
