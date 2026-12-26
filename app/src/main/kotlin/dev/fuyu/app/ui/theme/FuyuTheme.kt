package dev.fuyu.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Sakura's surface lightness and saturation with a winter-blue hue.
private val Light = lightColorScheme(
    primary = Color(0xFF345D87),
    background = Color.hsl(210f, 0.20f, 0.97f),
    surface = Color.hsl(210f, 0.20f, 0.97f),
    onBackground = Color.hsl(210f, 0.15f, 0.10f),
    onSurface = Color.hsl(210f, 0.15f, 0.10f),
    onSurfaceVariant = Color.hsl(210f, 0.12f, 0.30f),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFAFD7FF),
    background = Color.hsl(210f, 0.10f, 0.08f),
    surface = Color.hsl(210f, 0.10f, 0.08f),
    onBackground = Color.hsl(210f, 0.08f, 0.90f),
    onSurface = Color.hsl(210f, 0.08f, 0.90f),
    onSurfaceVariant = Color.hsl(210f, 0.08f, 0.76f),
)

@Composable
fun FuyuTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
