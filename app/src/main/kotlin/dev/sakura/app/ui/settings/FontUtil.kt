package dev.sakura.app.ui.settings

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import dev.sakura.app.data.ReaderPrefs

/** Шрифт читалки по идентификатору из настроек. Если файл импортированного шрифта не открылся, берём шрифт с засечками. */
@Composable
fun rememberReaderFont(fontId: String): FontFamily = remember(fontId) {
    when (fontId) {
        ReaderPrefs.FONT_SANS -> FontFamily.SansSerif
        ReaderPrefs.FONT_SERIF -> FontFamily.Serif
        else -> runCatching { FontFamily(Typeface.createFromFile(fontId)) }.getOrDefault(FontFamily.Serif)
    }
}
