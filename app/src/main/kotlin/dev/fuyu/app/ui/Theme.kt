package dev.fuyu.app.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.data.ThemePalette
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_DARK
import dev.fuyu.app.data.THEME_LIGHT

@Composable
fun FuyuTheme(prefs: AppThemePrefs, content: @Composable () -> Unit) {
    val preferredMode by prefs.mode.collectAsStateWithLifecycle()
    val scheduled by prefs.schedule.collectAsStateWithLifecycle()
    val dayHour by prefs.dayHour.collectAsStateWithLifecycle()
    val nightHour by prefs.nightHour.collectAsStateWithLifecycle()
    val hour by androidx.compose.runtime.produceState(java.time.LocalTime.now().hour, scheduled) {
        if (scheduled) while (true) { value = java.time.LocalTime.now().hour; kotlinx.coroutines.delay(30_000L) }
    }
    val palette by prefs.palette.collectAsStateWithLifecycle()
    val accent by prefs.accent.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val configuration = LocalConfiguration.current
    val scheme = remember(ctx, configuration, palette, accent, preferredMode, scheduled, dayHour, nightHour, hour, systemDark) {
        resolveFuyuScheme(ctx, preferredMode, scheduled, dayHour, nightHour, hour, systemDark, palette, accent)
    }

    ApplyWindowSystemBars(LocalView.current.context.findActivity()?.window, scheme.background)
    MaterialTheme(colorScheme = scheme, content = content)
}

private fun resolveFuyuScheme(context: Context, preferredMode: String, scheduled: Boolean,
    dayHour: Int, nightHour: Int, hour: Int, systemDark: Boolean, palette: ThemePalette, accent: Int): ColorScheme {
    val night = if (nightHour > dayHour) hour >= nightHour || hour < dayHour else if (nightHour < dayHour) hour >= nightHour && hour < dayHour else false
    val mode = if (scheduled && nightHour != dayHour) {
        if (night) if (preferredMode == THEME_AMOLED) THEME_AMOLED else THEME_DARK else THEME_LIGHT
    } else preferredMode
    val dark = when (mode) {
        THEME_LIGHT -> false
        THEME_DARK, THEME_AMOLED -> true
        else -> systemDark
    }
    val base = if (palette == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (palette.accent != null && palette.container != null) {
        val originalAccent = Color(palette.accent)
        val primary = if (dark) originalAccent else lerp(originalAccent, Color.Black, 0.53f)
        val container = if (dark) Color(palette.container) else lerp(Color(palette.container), Color.White, 0.85f)
        accentScheme(primary, dark).copy(
            primaryContainer = container, onPrimaryContainer = on(container),
            surfaceContainerHigh = container,
            surfaceContainerHighest = if (dark) lerp(container, originalAccent, 0.10f) else lerp(container, originalAccent, 0.10f),
        )
    } else accentScheme(Color(accent), dark)
    return if (dark && mode == THEME_AMOLED) base.toAmoled() else base
}

/** Android controls notification backgrounds; use the actual theme primary as the accent. */
internal fun notificationAccent(context: Context, prefs: AppThemePrefs): Int =
    resolveFuyuScheme(context, prefs.mode.value, prefs.schedule.value, prefs.dayHour.value, prefs.nightHour.value,
        java.time.LocalTime.now().hour,
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES,
        prefs.palette.value, prefs.accent.value).primary.toArgb()

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun hsl(h: Float, s: Float, l: Float): Color =
    Color(ColorUtils.HSLToColor(floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))))

/** Контрастный цвет текста на фоне заданного цвета. */
private fun on(c: Color): Color = if (c.luminance() > 0.5f) Color.Black else Color.White

private fun Color.luminance(): Float = ColorUtils.calculateLuminance(toArgb()).toFloat()

/** Схема из одного акцентного цвета: сам акцент идёт в primary, поверхности берут его оттенок с малой насыщенностью. */
private fun accentScheme(accent: Color, dark: Boolean): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(accent.toArgb(), hsl)
    val h = hsl[0]
    val s = hsl[1]
    val primaryContainer = hsl(h, s * 0.8f, if (dark) 0.25f else 0.88f)
    val secondary = hsl(h, s * 0.3f, if (dark) 0.72f else 0.38f)
    val secondaryContainer = hsl(h, s * 0.25f, if (dark) 0.24f else 0.88f)
    val tertiary = hsl((h + 60f) % 360f, s * 0.5f, if (dark) 0.72f else 0.40f)
    return if (dark) darkColorScheme(
        primary = accent, onPrimary = on(accent),
        primaryContainer = primaryContainer, onPrimaryContainer = on(primaryContainer),
        secondary = secondary, onSecondary = on(secondary),
        secondaryContainer = secondaryContainer, onSecondaryContainer = on(secondaryContainer),
        tertiary = tertiary, onTertiary = on(tertiary),
        background = hsl(h, 0.10f, 0.08f), onBackground = hsl(h, 0.08f, 0.90f),
        surface = hsl(h, 0.10f, 0.08f), onSurface = hsl(h, 0.08f, 0.90f),
        surfaceVariant = hsl(h, 0.10f, 0.20f), onSurfaceVariant = hsl(h, 0.08f, 0.76f),
        outline = hsl(h, 0.06f, 0.52f), outlineVariant = hsl(h, 0.08f, 0.28f),
        surfaceContainerLowest = hsl(h, 0.10f, 0.05f), surfaceContainerLow = hsl(h, 0.10f, 0.10f),
        surfaceContainer = hsl(h, 0.10f, 0.12f), surfaceContainerHigh = hsl(h, 0.10f, 0.16f),
        surfaceContainerHighest = hsl(h, 0.10f, 0.20f),
    ) else lightColorScheme(
        primary = accent, onPrimary = on(accent),
        primaryContainer = primaryContainer, onPrimaryContainer = on(primaryContainer),
        secondary = secondary, onSecondary = on(secondary),
        secondaryContainer = secondaryContainer, onSecondaryContainer = on(secondaryContainer),
        tertiary = tertiary, onTertiary = on(tertiary),
        background = hsl(h, 0.20f, 0.97f), onBackground = hsl(h, 0.15f, 0.10f),
        surface = hsl(h, 0.20f, 0.97f), onSurface = hsl(h, 0.15f, 0.10f),
        surfaceVariant = hsl(h, 0.18f, 0.90f), onSurfaceVariant = hsl(h, 0.12f, 0.30f),
        outline = hsl(h, 0.08f, 0.45f), outlineVariant = hsl(h, 0.12f, 0.80f),
        surfaceContainerLowest = Color.White, surfaceContainerLow = hsl(h, 0.20f, 0.95f),
        surfaceContainer = hsl(h, 0.20f, 0.93f), surfaceContainerHigh = hsl(h, 0.20f, 0.91f),
        surfaceContainerHighest = hsl(h, 0.20f, 0.89f),
    )
}

/** Чёрная тема (AMOLED): фон чисто чёрный, карточки и панели чуть светлее; цвета акцента не трогаем. */
private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = lerp(surfaceVariant, Color.Black, 0.5f),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(surfaceContainerLow, Color.Black, 0.7f),
    surfaceContainer = lerp(surfaceContainer, Color.Black, 0.6f),
    surfaceContainerHigh = lerp(surfaceContainerHigh, Color.Black, 0.5f),
    surfaceContainerHighest = lerp(surfaceContainerHighest, Color.Black, 0.4f),
)
