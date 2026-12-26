@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.sakura.app.ui.settings

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatLineSpacing
import androidx.compose.material.icons.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.data.ReaderPrefs

/**
 * Дополнительные настройки читалки: интервалы и поля, выравнивание, начертание текста, а также свой CSS и JavaScript
 * для страниц сайта внутри приложения.
 */
@Composable
fun ReaderTypographySection(prefs: ReaderPrefs) {
    val lineSpacing by prefs.lineSpacing.collectAsStateWithLifecycle()
    val gap by prefs.paragraphGap.collectAsStateWithLifecycle()
    val margin by prefs.margin.collectAsStateWithLifecycle()
    val align by prefs.align.collectAsStateWithLifecycle()
    val indent by prefs.indent.collectAsStateWithLifecycle()
    val bold by prefs.bold.collectAsStateWithLifecycle()
    val italic by prefs.italic.collectAsStateWithLifecycle()
    val shadow by prefs.shadow.collectAsStateWithLifecycle()

    val volume by prefs.volumeScroll.collectAsStateWithLifecycle()
    val awake by prefs.keepAwake.collectAsStateWithLifecycle()
    val orientation by prefs.lockOrientation.collectAsStateWithLifecycle()
    val brightness by prefs.readerBrightness.collectAsStateWithLifecycle()
    val letters by prefs.letterSpacing.collectAsStateWithLifecycle()
    val weight by prefs.fontWeight.collectAsStateWithLifecycle()
    val preload by prefs.preloadNext.collectAsStateWithLifecycle()
    val paged by prefs.pagedReader.collectAsStateWithLifecycle()

    Text(uiText(R.string.reader_controls), style = MaterialTheme.typography.titleSmall)
    ReaderOption(Icons.Default.VolumeUp, R.string.reader_volume, volume, prefs::setVolumeScroll)
    ReaderOption(Icons.Default.Visibility, R.string.reader_awake, awake, prefs::setKeepAwake)
    ReaderOption(Icons.Default.ScreenRotation, R.string.reader_orientation, orientation, prefs::setLockOrientation)
    ReaderOption(Icons.Default.Brightness6, R.string.reader_system_brightness, brightness < 0f) { prefs.setReaderBrightness(if (it) -1f else 0.5f) }
    if (brightness >= 0f) ValueSlider(Icons.Default.BrightnessHigh, uiText(R.string.reader_brightness), "${(brightness * 100).toInt()}%", brightness, 0.01f..1f, prefs::setReaderBrightness)
    ReaderOption(Icons.Default.MenuBook, R.string.reader_paged, paged, prefs::setPagedReader)
    Text(uiText(R.string.reader_paged_hint), style = MaterialTheme.typography.bodySmall)
    TapLayoutSection(prefs)
    ReaderOption(Icons.Default.CloudDownload, R.string.reader_prefetch, preload, prefs::setPreloadNext)
    Text(uiText(R.string.reader_prefetch_hint), style = MaterialTheme.typography.bodySmall)
    Text(uiText(R.string.ui_421), style = MaterialTheme.typography.titleSmall)
    ValueSlider(Icons.Default.SpaceBar, uiText(R.string.reader_letter_spacing), "%.2f sp".format(letters), letters, 0f..3f, prefs::setLetterSpacing)
    ValueSlider(Icons.Default.FormatBold, uiText(R.string.reader_weight), weight.toString(), weight.toFloat(), 100f..900f) { prefs.setFontWeight(it.toInt().coerceIn(100, 900)); prefs.setBold(false) }
    ValueSlider(Icons.Default.FormatLineSpacing, uiText(R.string.ui_422), "%.2f".format(lineSpacing), lineSpacing, 1.0f..2.4f) { prefs.setLineSpacing(it) }
    ValueSlider(Icons.Default.FormatLineSpacing, uiText(R.string.ui_423), "${gap.toInt()} dp", gap, 0f..40f) { prefs.setParagraphGap(it) }
    ValueSlider(Icons.Default.FormatIndentIncrease, uiText(R.string.ui_424), "${margin.toInt()} dp", margin, 0f..48f) { prefs.setMargin(it) }

    Text(uiText(R.string.ui_425), style = MaterialTheme.typography.titleSmall)
    // Выравнивание: полоска из равных кнопок с иконкой и подписью.
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp)) {
            AlignItem(Icons.Default.Language, uiText(R.string.ui_426), align == ReaderPrefs.ALIGN_SOURCE, Modifier.weight(1f)) { prefs.setAlign(ReaderPrefs.ALIGN_SOURCE) }
            AlignItem(Icons.AutoMirrored.Filled.FormatAlignLeft, uiText(R.string.ui_427), align == ReaderPrefs.ALIGN_LEFT, Modifier.weight(1f)) { prefs.setAlign(ReaderPrefs.ALIGN_LEFT) }
            AlignItem(Icons.Default.FormatAlignCenter, uiText(R.string.ui_428), align == ReaderPrefs.ALIGN_CENTER, Modifier.weight(1f)) { prefs.setAlign(ReaderPrefs.ALIGN_CENTER) }
            AlignItem(Icons.Default.FormatAlignJustify, uiText(R.string.ui_429), align == ReaderPrefs.ALIGN_JUSTIFY, Modifier.weight(1f)) { prefs.setAlign(ReaderPrefs.ALIGN_JUSTIFY) }
            AlignItem(Icons.AutoMirrored.Filled.FormatAlignRight, uiText(R.string.ui_430), align == ReaderPrefs.ALIGN_RIGHT, Modifier.weight(1f)) { prefs.setAlign(ReaderPrefs.ALIGN_RIGHT) }
        }
    }

    Text(uiText(R.string.ui_431), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = indent, onClick = { prefs.setIndent(!indent) }, label = { Text(uiText(R.string.ui_432)) })
        FilterChip(selected = bold, onClick = { prefs.setBold(!bold) }, label = { Text(uiText(R.string.ui_433)) })
        FilterChip(selected = italic, onClick = { prefs.setItalic(!italic) }, label = { Text(uiText(R.string.ui_434)) })
        FilterChip(selected = shadow, onClick = { prefs.setShadow(!shadow) }, label = { Text(uiText(R.string.ui_435)) })
    }


}

@Composable
private fun ReaderOption(icon: ImageVector, label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        SettingsLabel(icon, modifier = Modifier.weight(1f)) { Text(uiText(label), modifier = Modifier.weight(1f)) }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ValueSlider(icon: ImageVector, label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SettingsLabel(icon, modifier = Modifier.weight(1f)) { Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)) }
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun AlignItem(icon: ImageVector, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(vertical = 8.dp, horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
