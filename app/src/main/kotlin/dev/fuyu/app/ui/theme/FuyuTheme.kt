package dev.fuyu.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.domain.theme.ThemeMode

@Composable
fun FuyuTheme(prefs: AppThemePrefs, content: @Composable () -> Unit) {
    val mode by prefs.themeMode.collectAsStateWithLifecycle()
    val accent by prefs.accent.collectAsStateWithLifecycle()
    val materialYou by prefs.materialYou.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val context = LocalContext.current
    val view = LocalView.current
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> systemDark
    }
    val dynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = remember(context, mode, accent, materialYou, systemDark) {
        val base = if (materialYou && dynamicAvailable) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            accentColorScheme(Color(accent), dark)
        }
        if (mode == ThemeMode.AMOLED) base.toAmoled() else base
    }

    SideEffect {
        context.findActivity()?.window?.let { window ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            val lightSystemBars = scheme.surface.luminance() > 0.5f
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightSystemBars
                isAppearanceLightNavigationBars = lightSystemBars
            }
        }
    }

    MaterialTheme(colorScheme = scheme, content = content)
}

private fun accentColorScheme(accent: Color, dark: Boolean): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(accent.toArgb(), hsl)
    val hue = hsl[0]
    val saturation = hsl[1]
    val primaryContainer = tonal(hue, saturation * 0.8f, if (dark) 0.25f else 0.88f)
    val secondary = tonal(hue, saturation * 0.3f, if (dark) 0.72f else 0.38f)
    val secondaryContainer = tonal(hue, saturation * 0.25f, if (dark) 0.24f else 0.88f)
    val tertiary = tonal((hue + 60f) % 360f, saturation * 0.5f, if (dark) 0.72f else 0.40f)

    return if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = readableText(accent),
            primaryContainer = primaryContainer,
            onPrimaryContainer = readableText(primaryContainer),
            secondary = secondary,
            onSecondary = readableText(secondary),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = readableText(secondaryContainer),
            tertiary = tertiary,
            onTertiary = readableText(tertiary),
            background = tonal(hue, 0.10f, 0.08f),
            onBackground = tonal(hue, 0.08f, 0.90f),
            surface = tonal(hue, 0.10f, 0.08f),
            onSurface = tonal(hue, 0.08f, 0.90f),
            surfaceVariant = tonal(hue, 0.10f, 0.20f),
            onSurfaceVariant = tonal(hue, 0.08f, 0.76f),
            outline = tonal(hue, 0.06f, 0.52f),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = readableText(accent),
            primaryContainer = primaryContainer,
            onPrimaryContainer = readableText(primaryContainer),
            secondary = secondary,
            onSecondary = readableText(secondary),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = readableText(secondaryContainer),
            tertiary = tertiary,
            onTertiary = readableText(tertiary),
            background = tonal(hue, 0.20f, 0.97f),
            onBackground = tonal(hue, 0.15f, 0.10f),
            surface = tonal(hue, 0.20f, 0.97f),
            onSurface = tonal(hue, 0.15f, 0.10f),
            surfaceVariant = tonal(hue, 0.18f, 0.90f),
            onSurfaceVariant = tonal(hue, 0.12f, 0.30f),
            outline = tonal(hue, 0.08f, 0.45f),
        )
    }
}

private fun tonal(hue: Float, saturation: Float, lightness: Float): Color =
    Color.hsl(hue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))

private fun readableText(color: Color): Color =
    if (color.luminance() > 0.5f) Color.Black else Color.White

private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF242424),
    surfaceVariant = Color(0xFF171717),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF0D0D0D),
    surfaceContainerHigh = Color(0xFF121212),
    surfaceContainerHighest = Color(0xFF171717),
)

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
