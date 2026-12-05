package com.localcodeagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DevBackground = Color(0xFF0D1117)
val DevSurface = Color(0xFF161B22)
val DevSurfaceVariant = Color(0xFF21262D)
val DevBorder = Color(0xFF30363D)
val DevAccent = Color(0xFF58A6FF)
val DevGreen = Color(0xFF3FB950)
val DevRed = Color(0xFFF85149)
val DevYellow = Color(0xFFD29922)
val DevTextPrimary = Color(0xFFE6EDF3)
val DevTextSecondary = Color(0xFF8B949E)

private val DarkDeveloperScheme = darkColorScheme(
    primary = DevAccent,
    onPrimary = Color(0xFF0A0E14),
    secondary = DevGreen,
    onSecondary = Color(0xFF0A0E14),
    background = DevBackground,
    onBackground = DevTextPrimary,
    surface = DevSurface,
    onSurface = DevTextPrimary,
    surfaceVariant = DevSurfaceVariant,
    onSurfaceVariant = DevTextSecondary,
    error = DevRed,
    outline = DevBorder
)

@Composable
fun LocalCodeAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkDeveloperScheme,
        content = content
    )
}
