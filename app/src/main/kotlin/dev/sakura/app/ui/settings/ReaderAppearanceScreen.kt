package dev.sakura.app.ui.settings

import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Code

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.uiText

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.sakura.app.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.data.ReaderPrefs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import kotlin.math.roundToInt
import dev.sakura.app.ui.SakuraAlertDialog

private val BG_COLORS get() = listOf<Pair<String, Int?>>(
    uiText(R.string.ui_356) to null,
    uiText(R.string.ui_357) to 0xFFFFFFFF.toInt(),
    uiText(R.string.ui_358) to 0xFFF4ECD8.toInt(),
    uiText(R.string.ui_359) to 0xFFE6E6E6.toInt(),
    uiText(R.string.ui_360) to 0xFF202020.toInt(),
    uiText(R.string.ui_361) to 0xFF000000.toInt(),
)
private val TEXT_COLORS get() = listOf<Pair<String, Int?>>(
    uiText(R.string.ui_356) to null,
    uiText(R.string.ui_361) to 0xFF000000.toInt(),
    uiText(R.string.ui_362) to 0xFF3B2F2F.toInt(),
    uiText(R.string.ui_363) to 0xFFB0B0B0.toInt(),
    uiText(R.string.ui_359) to 0xFFE6E6E6.toInt(),
    uiText(R.string.ui_357) to 0xFFFFFFFF.toInt(),
)

/** Оформление читалки: размер шрифта, цвета текста и фона, шрифт (в том числе свой файл .ttf/.otf). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAppearanceScreen(onBack: () -> Unit, vm: ReaderAppearanceViewModel = koinViewModel()) {
    val prefs = vm.prefs
    val fontSize by prefs.fontSize.collectAsStateWithLifecycle()
    val textColor by prefs.textColor.collectAsStateWithLifecycle()
    val bgColor by prefs.bgColor.collectAsStateWithLifecycle()
    val fontId by prefs.fontId.collectAsStateWithLifecycle()
    val fonts by prefs.fonts.collectAsStateWithLifecycle()
    val family = rememberReaderFont(fontId)
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    /** "bg" или "text" — для какого цвета открыт диалог «Свой цвет». */
    var customFor by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            error = if (prefs.importFont(uri)) null else uiText(R.string.ui_364)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiText(R.string.ui_365)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = { TextButton(onClick = { prefs.resetAppearance() }) { Text(uiText(R.string.ui_102)) } },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Preview(fontSize, textColor, bgColor, family)

            SettingsLabel(Icons.Default.FormatSize) { Text(uiText(R.string.ui_366, fontSize.toInt()), style = MaterialTheme.typography.titleSmall) }
            Slider(value = fontSize, onValueChange = { prefs.setFontSize(it) }, valueRange = 14f..30f)

            SettingsLabel(Icons.Default.Palette) { Text(uiText(R.string.ui_367), style = MaterialTheme.typography.titleSmall) }
            ColorRow(BG_COLORS, bgColor, onPick = { prefs.setBgColor(it) }, onCustom = { customFor = "bg" })

            SettingsLabel(Icons.Default.FormatColorText) { Text(uiText(R.string.ui_368), style = MaterialTheme.typography.titleSmall) }
            ColorRow(TEXT_COLORS, textColor, onPick = { prefs.setTextColor(it) }, onCustom = { customFor = "text" })

            SettingsLabel(Icons.Default.FontDownload) { Text(uiText(R.string.ui_369), style = MaterialTheme.typography.titleSmall) }
            FontRow(uiText(R.string.ui_370), selected = fontId == ReaderPrefs.FONT_SANS, onDelete = null) {
                prefs.setFont(ReaderPrefs.FONT_SANS)
            }
            FontRow(uiText(R.string.ui_371), selected = fontId == ReaderPrefs.FONT_SERIF, onDelete = null) {
                prefs.setFont(ReaderPrefs.FONT_SERIF)
            }
            fonts.forEach { f ->
                FontRow(f.name, selected = fontId == f.path, onDelete = {
                    try { prefs.removeFont(f) } catch (_: Exception) { error = uiText(R.string.ui_025) }
                }) { prefs.setFont(f.path) }
            }
            SakuraTonalButton(
                onClick = {
                    picker.launch(
                        arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { SettingsLabel(Icons.Default.Add) { Text(uiText(R.string.ui_372)) } }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            ReaderTypographySection(prefs)
            ReaderRendererSection(prefs)
        }
    }

    customFor?.let { which ->
        val isBg = which == "bg"
        val start = (if (isBg) bgColor else textColor) ?: if (isBg) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        ColorPickerDialog(
            initial = start,
            onDismiss = { customFor = null },
            onPick = { c ->
                if (isBg) prefs.setBgColor(c) else prefs.setTextColor(c)
                customFor = null
            },
        )
    }
}

@Composable
private fun Preview(fontSize: Float, textColor: Int?, bgColor: Int?, family: FontFamily) {
    val bg = bgColor?.let { Color(it) } ?: MaterialTheme.colorScheme.background
    val fg = textColor?.let { Color(it) } ?: MaterialTheme.colorScheme.onBackground
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .background(bg)
            .padding(16.dp)
    ) {
        Text(uiText(R.string.ui_373), fontSize = (fontSize * 1.4f).sp, fontWeight = FontWeight.Bold, color = fg, fontFamily = family)
        Text(
            uiText(R.string.ui_374),
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.55f).sp,
            color = fg,
            fontFamily = family,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun ColorRow(
    options: List<Pair<String, Int?>>,
    current: Int?,
    onPick: (Int?) -> Unit,
    onCustom: () -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        options.forEach { (label, c) ->
            Swatch(
                color = c?.let { Color(it) },
                label = label,
                selected = current == c,
                icon = if (c == null) Icons.Default.Brightness6 else null,
            ) { onPick(c) }
        }
        val customSelected = current != null && options.none { it.second == current }
        Swatch(color = current?.takeIf { customSelected }?.let { Color(it) }, label = uiText(R.string.ui_068), selected = customSelected, icon = Icons.Default.Palette) {
            onCustom()
        }
    }
}

@Composable
private fun Swatch(color: Color?, label: String, selected: Boolean, icon: ImageVector?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(color ?: MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = CircleShape,
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun FontRow(name: String, selected: Boolean, onDelete: (() -> Unit)?, onClick: () -> Unit) {
    if (onDelete != null) {
        ListItem(
            headlineContent = { Text(name) },
            leadingContent = { RadioButton(selected = selected, onClick = null) },
            trailingContent = { IconButton(onClick = onDelete) { Icon(Icons.Default.Close, uiText(R.string.ui_375)) } },
            modifier = Modifier.clickable(onClick = onClick),
        )
    } else {
        ListItem(
            headlineContent = { Text(name) },
            leadingContent = { RadioButton(selected = selected, onClick = null) },
            modifier = Modifier.clickable(onClick = onClick),
        )
    }
}

@Composable
internal fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var text by remember { mutableStateOf(String.format("#%06X", initial and 0xFFFFFF)) }
    val parsed = parseHexColor(text)
    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.ui_376)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(parsed?.let { Color(it) } ?: MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(9) },
                    label = { Text(uiText(R.string.ui_377)) },
                    placeholder = { Text("#RRGGBB") },
                    singleLine = true,
                    isError = parsed == null,
                    supportingText = { Text(if (parsed == null) uiText(R.string.ui_378) else uiText(R.string.ui_379)) },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                )
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onPick) }, enabled = parsed != null) { Text(uiText(R.string.ui_380)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}

/** «#RGB», «#RRGGBB» или «#AARRGGBB» (решётка необязательна) -> ARGB. null, если запись неверная. */
internal fun parseHexColor(raw: String): Int? {
    val h = raw.trim().removePrefix("#")
    if (h.isEmpty() || !h.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
    return when (h.length) {
        3 -> h.map { "$it$it" }.joinToString("").toLong(16).toInt() or 0xFF000000.toInt()
        6 -> (h.toLong(16) or 0xFF000000L).toInt()
        8 -> h.toLong(16).toInt()
        else -> null
    }
}

@Composable
private fun ReaderRendererSection(prefs: ReaderPrefs) {
    val web by prefs.webReader.collectAsStateWithLifecycle()
    val enhanced by prefs.enhancedNative.collectAsStateWithLifecycle()
    val css by prefs.chapterCss.collectAsStateWithLifecycle()
    val js by prefs.chapterJs.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.reader_render_engine), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        ListItem(
            headlineContent = { Text("WebView") },
            leadingContent = { SettingsIcon(Icons.Default.Language) },
            supportingContent = { Text(stringResource(R.string.render_web_description)) },
            trailingContent = { androidx.compose.material3.Switch(checked = web, onCheckedChange = prefs::setWebReader) },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.reader_enhanced_native)) },
            leadingContent = { SettingsIcon(Icons.Default.Article, !web) },
            supportingContent = { Text(stringResource(R.string.reader_webview_fallback)) },
            trailingContent = { androidx.compose.material3.Switch(checked = enhanced, onCheckedChange = prefs::setEnhancedNative, enabled = !web) },
        )
        androidx.compose.material3.OutlinedTextField(value = css, onValueChange = prefs::setChapterCss,
            label = { Text(stringResource(R.string.render_css)) }, leadingIcon = { SettingsIcon(Icons.Default.Code) }, minLines = 3, modifier = Modifier.fillMaxWidth())
        androidx.compose.material3.OutlinedTextField(value = js, onValueChange = prefs::setChapterJs,
            label = { Text(stringResource(R.string.render_js)) }, leadingIcon = { SettingsIcon(Icons.Default.Code) }, minLines = 3, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.render_scripts_note), style = MaterialTheme.typography.bodySmall)
    }
}
