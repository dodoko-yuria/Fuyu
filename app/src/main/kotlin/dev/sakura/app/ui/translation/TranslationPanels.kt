@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.sakura.app.ui.translation

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.ui.graphics.vector.ImageVector
import dev.sakura.app.ui.settings.SettingsIcon
import dev.sakura.app.ui.settings.SettingsLabel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.data.Choice
import dev.sakura.app.data.Languages
import dev.sakura.app.data.Provider
import dev.sakura.app.data.TranslationChoices
import dev.sakura.app.data.TranslationSettings
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.settings.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Настройки перевода одной страницей без нумерации.
 * Вкладок нет, раскрывается только «Промпт». [status] показывается сверху (в шторке читалки).
 */
@Composable
fun TranslationPanels(vm: TranslationUiViewModel, novelKey: String? = null, status: (@Composable () -> Unit)? = null) {
    val initial = remember(vm.prefs, novelKey) {
        if (novelKey == null) vm.prefs.state.value else vm.prefs.ensureNovelProfile(novelKey)
    }
    val global by vm.settings.collectAsStateWithLifecycle()
    val novelSettings by vm.prefs.novelSettings.collectAsStateWithLifecycle()
    val s = if (novelKey == null) global else (novelSettings[novelKey] ?: initial).copy(keys = global.keys)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        TranslationProfileControls(vm.prefs, novelKey)
        Spacer(Modifier.height(16.dp))
        status?.invoke()
        if (status != null) Spacer(Modifier.height(24.dp))
        Step(Icons.Default.Translate, uiText(R.string.ui_117), uiText(R.string.ui_118)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LangPicker(uiText(R.string.ui_119), s.source, Modifier.weight(1f)) { c -> vm.prefs.updateFor(novelKey) { it.copy(source = c) } }
                IconButton(onClick = { vm.prefs.updateFor(novelKey) { it.copy(source = it.target, target = it.source) } }) { Icon(Icons.Default.SwapHoriz, uiText(R.string.ui_120)) }
                LangPicker(uiText(R.string.ui_121), s.target, Modifier.weight(1f)) { c -> vm.prefs.updateFor(novelKey) { it.copy(target = c) } }
            }
        }
        Step(Icons.Default.Edit, uiText(R.string.ui_127)) { PromptSection(s, vm, novelKey) }
        Step(Icons.Default.Cloud, uiText(R.string.ui_122), uiText(R.string.ui_123)) { ProviderRow(s, vm, novelKey) }
        Step(Icons.Default.VpnKey, uiText(R.string.ui_124)) { AccessAndModel(s, vm, novelKey) }
        Step(Icons.Default.Speed, uiText(R.string.ui_125), uiText(R.string.ui_126)) { SpeedRow(s, vm, novelKey) }
        Step(Icons.Default.Schedule, uiText(R.string.translation_delay)) {
            Text(uiText(R.string.translation_delay_value, s.delayMs))
            Slider(value = s.delayMs.toFloat(), onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(delayMs = (v.toInt() / 100 * 100).coerceIn(0, 5000)) } }, valueRange = 0f..5000f, steps = 49)
        }
        Step(Icons.Default.Refresh, uiText(R.string.translation_retry_title)) { RetrySettings(s, vm, novelKey) }
        Step(Icons.Default.Storage, uiText(R.string.ui_128), last = true) { CacheAndLogs(s, vm, novelKey) }
    }
}

@Composable
private fun RetrySettings(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingsLabel(Icons.Default.Refresh, modifier = Modifier.weight(1f)) { Text(uiText(R.string.translation_retry_enabled), Modifier.weight(1f)) }
        Switch(checked = s.retryEnabled, onCheckedChange = { enabled -> vm.prefs.updateFor(novelKey) { it.copy(retryEnabled = enabled) } })
    }
    if (s.retryEnabled) {
        Text(uiText(R.string.translation_retry_count, s.retryCount), style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.retryCount.toFloat(), onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(retryCount = v.toInt().coerceIn(1, 10)) } },
            valueRange = 1f..10f, steps = 8)
        Text(uiText(R.string.translation_retry_delay, s.retryDelaySeconds), style = MaterialTheme.typography.bodyMedium)
        Slider(value = s.retryDelaySeconds.toFloat(), onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(retryDelaySeconds = v.toInt().coerceIn(1, 60)) } },
            valueRange = 1f..60f, steps = 58)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsLabel(Icons.Default.TrendingUp, modifier = Modifier.weight(1f)) { Text(uiText(R.string.translation_retry_backoff), Modifier.weight(1f)) }
            Switch(checked = s.retryBackoff, onCheckedChange = { enabled -> vm.prefs.updateFor(novelKey) { it.copy(retryBackoff = enabled) } })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsIcon(Icons.Default.Warning)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(uiText(R.string.translation_review_suspect))
                Text(uiText(R.string.translation_review_hint), style = MaterialTheme.typography.bodySmall)
            }
            Switch(s.reviewSuspect, { v -> vm.prefs.updateFor(novelKey) { it.copy(reviewSuspect = v) } })
        }
        Text(uiText(R.string.translation_retry_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- каркас «ступеней»

/** Обычный раздел без нумерации и intrinsic-измерений. */
@Composable
private fun Step(icon: ImageVector, title: String, hint: String? = null, last: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = if (last) 8.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsLabel(icon) { Text(title, style = MaterialTheme.typography.titleMedium) }
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun ChoiceInfo(c: Choice) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(c.title, style = MaterialTheme.typography.titleSmall)
            Text(uiText(R.string.ui_129, c.scenario), style = MaterialTheme.typography.bodySmall)
            Text(uiText(R.string.ui_130, c.advantage), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------------------------------------------------------------- 1. языки

@Composable
private fun LangPicker(label: String, value: String, modifier: Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        SakuraTonalButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(Languages.title(value), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (open) {
            var query by rememberSaveable { mutableStateOf("") }
            var chosen by rememberSaveable(value) { mutableStateOf(value) }
            val matches = remember(query) { Languages.all.filter { l -> listOf(l.title, l.english, l.code).any { it.contains(query, ignoreCase = true) } } }
            SakuraAlertDialog(
                onDismissRequest = { open = false },
                title = { Text(label) },
                text = {
                    Column {
                        OutlinedTextField(query, { query = it }, label = { Text(uiText(R.string.ui_104)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        LazyColumn(Modifier.heightIn(max = 360.dp)) {
                            if (matches.isEmpty()) item { Text(uiText(R.string.list_empty_search), Modifier.padding(vertical = 12.dp)) }
                            items(matches, key = { it.code }) { l ->
                                dev.sakura.app.ui.settings.SettingsRadioRow(l.title, l.code == chosen) { chosen = l.code }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { onPick(chosen); open = false }) { Text(uiText(R.string.library_action_ok)) } },
                dismissButton = { TextButton(onClick = { open = false }) { Text(uiText(R.string.ui_103)) } },
            )
        }
    }
}

// ---------------------------------------------------------------- 2. провайдер (в строчку)

@Composable
private fun ProviderRow(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Provider.entries.filter { it.isSelected }.forEach { p ->
            val ready = !p.needsKey || s.keys[p.id].orEmpty().isNotBlank()
            FilterChip(
                selected = s.provider == p.id,
                onClick = { vm.prefs.updateFor(novelKey) { it.copy(provider = p.id) } },
                label = { Text(p.title) },
                // Точка у названия: зелёная, если провайдер готов к работе (ключ добавлен или ключ не нужен).
                leadingIcon = {
                    if (s.provider == p.id) Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                    else Box(Modifier.size(8.dp).background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                },
            )
        }
    }
}

// ---------------------------------------------------------------- 3. доступ и модель

@Composable
private fun AccessAndModel(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    val uri = LocalUriHandler.current
    var show by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }

    if (!s.prov.isSelected) {
        Text(
            uiText(R.string.translation_select_provider),
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    OutlinedTextField(
        value = s.keys[s.provider].orEmpty(),
        onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(keys = it.keys + (it.provider to v.trim())) } },
        label = { Text(uiText(R.string.ui_133, s.prov.title)) },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, uiText(R.string.ui_134)) } },
        modifier = Modifier.fillMaxWidth(),
    )
    SakuraTonalButton(onClick = { uri.openUri(s.prov.keyUrl) }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.ui_135)) }
    Text(uiText(R.string.ui_136), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    SakuraTonalButton(onClick = { picker = true; vm.refreshModels(novelKey) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(uiText(R.string.ui_137), style = MaterialTheme.typography.labelSmall)
            Text(s.model)
        }
        Icon(Icons.Default.KeyboardArrowDown, uiText(R.string.ui_138))
    }
    if (s.prov == Provider.GEMINI) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(uiText(R.string.ui_139))
                Text(
                    uiText(R.string.ui_140),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = s.relaxGeminiFilters, onCheckedChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(relaxGeminiFilters = v) } })
        }
    }
    if (picker) ModelPicker(s, vm, novelKey) { picker = false }
}

@Composable
private fun ModelPicker(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?, onClose: () -> Unit) {
    val fetched by vm.models.collectAsStateWithLifecycle()
    val ui = fetched.takeIf { it.provider == s.provider } ?: ModelsUi()
    val choices = (ui.list + s.model).distinct()
    var filter by rememberSaveable(s.provider) { mutableStateOf("") }
    var chosen by rememberSaveable(novelKey, s.provider, s.model) { mutableStateOf(s.model) }
    val matches = remember(choices, filter) { choices.filter { it.contains(filter, ignoreCase = true) } }
    SakuraAlertDialog(
        onDismissRequest = onClose,
        title = { Text(uiText(R.string.ui_141, s.prov.title)) },
        text = {
            Column {
                OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text(uiText(R.string.ui_104)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = !ui.loading, onClick = { vm.refreshModels(novelKey, force = true) }) { Text(uiText(R.string.ui_142)) }
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                if (!ui.loading && ui.error == null && ui.list.isEmpty()) Text(uiText(R.string.model_list_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                    if (!ui.loading && matches.isEmpty()) item { Text(uiText(R.string.list_empty_search), Modifier.padding(vertical = 12.dp)) }
                    items(matches, key = { it }) { model ->
                        dev.sakura.app.ui.settings.SettingsRadioRow(model, model == chosen) { chosen = model }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotBlank(), onClick = {
            vm.prefs.updateFor(novelKey) { it.copy(models = it.models + (it.provider to chosen)) }
            onClose()
        }) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(uiText(R.string.ui_103)) } },
    )
}

// ---------------------------------------------------------------- 4. скорость

@Composable
private fun SpeedRow(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TranslationChoices.batches.forEach { (id, _, _) ->
            FilterChip(
                selected = s.batch == id,
                onClick = { vm.prefs.updateFor(novelKey) { it.copy(batch = id) } },
                label = { Text(id, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ---------------------------------------------------------------- 5. промпт (раскрывается)

@Composable
private fun PromptSection(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val styleTitle = TranslationChoices.styles.firstOrNull { it.id == s.style }?.title.orEmpty()
    val modeTitle = TranslationChoices.modes.firstOrNull { it.id == s.promptMode }?.title.orEmpty()

    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$modeTitle · $styleTitle", style = MaterialTheme.typography.titleSmall)
                Text(uiText(R.string.ui_144), style = MaterialTheme.typography.bodySmall)
            }
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
    }
    if (!open) return

    if (s.prov in setOf(Provider.OPENROUTER, Provider.NVIDIA, Provider.OLLAMA) && s.promptMode == "adult") {
        Text(uiText(R.string.ui_146), style = MaterialTheme.typography.bodySmall)
    }
    Text(uiText(R.string.ui_147), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TranslationChoices.modes.forEach { m ->
            FilterChip(
                selected = s.promptMode == m.id,
                onClick = { vm.prefs.updateFor(novelKey) { it.copy(promptMode = m.id) } },
                label = { Text(m.title, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    TranslationChoices.modes.firstOrNull { it.id == s.promptMode }?.let { ChoiceInfo(it) }

    Text(uiText(R.string.ui_148), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TranslationChoices.styles.forEach { c -> FilterChip(selected = s.style == c.id, onClick = { vm.prefs.updateFor(novelKey) { it.copy(style = c.id) } }, label = { Text(c.title) }) }
    }
    TranslationChoices.styles.firstOrNull { it.id == s.style }?.let { ChoiceInfo(it) }

    Text(uiText(R.string.ui_149), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TranslationChoices.modifiers.forEach { c ->
            val on = c.id in s.modifiers
            FilterChip(selected = on, onClick = { vm.prefs.updateFor(novelKey) { it.copy(modifiers = if (on) it.modifiers - c.id else it.modifiers + c.id) } }, label = { Text(c.title) })
        }
    }
    if ("custom" in s.modifiers) {
        CustomPromptEditor(s.customModifier, novelKey) { value ->
            vm.prefs.updateFor(novelKey) { it.copy(customModifier = value) }
        }
    }

    Text(uiText(R.string.ui_150), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TranslationChoices.generation.forEach { g ->
            FilterChip(
                selected = s.genPreset == g.choice.id,
                onClick = { vm.prefs.updateFor(novelKey) { it.copy(genPreset = g.choice.id, temperature = g.temperature, topP = g.topP, topK = g.topK) } },
                label = { Text(g.choice.title) },
            )
        }
    }
    TranslationChoices.generation.firstOrNull { it.choice.id == s.genPreset }?.let { ChoiceInfo(it.choice) }
    LabeledSlider(uiText(R.string.ui_151), "%.2f".format(s.temperature), s.temperature, 0f..2f) { v -> vm.prefs.updateFor(novelKey) { it.copy(temperature = v, genPreset = "custom") } }
    LabeledSlider("Top P", "%.3f".format(s.topP).trimEnd('0').trimEnd('.'), s.topP, 0.1f..1f) { v -> vm.prefs.updateFor(novelKey) { it.copy(topP = v, genPreset = "custom") } }
    LabeledSlider("Top K", s.topK.toString(), s.topK.toFloat(), 1f..100f) { v -> vm.prefs.updateFor(novelKey) { it.copy(topK = v.toInt(), genPreset = "custom") } }
    var contextOpen by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable { contextOpen = !contextOpen }) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(uiText(R.string.translation_context), style = MaterialTheme.typography.titleSmall)
                Text(uiText(R.string.translation_context_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (contextOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
    }
    if (contextOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText(R.string.translation_context_enabled), Modifier.weight(1f))
            androidx.compose.material3.Switch(s.contextEnabled, { enabled -> vm.prefs.updateFor(novelKey) { it.copy(contextEnabled = enabled) } })
        }
        if (s.contextEnabled) {
            Column {
                Text(uiText(R.string.translation_context_depth, s.contextDepth), style = MaterialTheme.typography.bodyMedium)
                Slider(value = s.contextDepth.toFloat(), onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(contextDepth = v.toInt().coerceIn(1, 5)) } }, valueRange = 1f..5f, steps = 3)
                Text(uiText(R.string.translation_context_limit, s.contextChars), style = MaterialTheme.typography.bodyMedium)
                Slider(value = s.contextChars.toFloat(), onValueChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(contextChars = ((v.toInt() + 500) / 1000 * 1000).coerceIn(2000, 8000)) } }, valueRange = 2000f..8000f, steps = 5)
                Text(uiText(R.string.translation_context_cost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun CustomPromptEditor(value: String, novelKey: String?, onChange: (String) -> Unit) {
    var expanded by rememberSaveable(novelKey) { mutableStateOf(true) }
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().clickable {
                if (expanded) focus.clearFocus()
                expanded = !expanded
            }) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(uiText(if (novelKey == null) R.string.translation_global_prompt else R.string.translation_novel_prompt), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    uiText(if (expanded) R.string.translation_prompt_collapse else R.string.translation_prompt_expand))
            }
        }
        if (expanded) {
            OutlinedTextField(value = value, onValueChange = onChange, minLines = 2, modifier = Modifier.fillMaxWidth())
        } else if (value.isNotBlank()) {
            Text(value, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LabeledSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
    }
}

// ---------------------------------------------------------------- 6. кэш и журнал

@Composable
private fun CacheAndLogs(s: TranslationSettings, vm: TranslationUiViewModel, novelKey: String?) {
    val size by vm.cacheSize.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var showLogs by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingsIcon(Icons.Default.Storage)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(uiText(R.string.ui_152))
            Text(uiText(R.string.ui_153, formatBytes(size)), style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = s.cache, onCheckedChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(cache = v) } })
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingsIcon(Icons.Default.Image)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(uiText(R.string.translation_save_images))
            Text(uiText(R.string.translation_save_images_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = s.saveIllustrations && s.cache, enabled = s.cache,
            onCheckedChange = { v -> vm.prefs.updateFor(novelKey) { it.copy(saveIllustrations = v) } })
    }

    val usage by vm.prefs.tokenUsage.collectAsStateWithLifecycle()
    Step(Icons.Default.BarChart, uiText(R.string.translation_usage), uiText(R.string.translation_usage_hint)) {
        usage.entries.filter { Provider.byId(it.key).isSelected }.sortedBy { it.key }.forEach { (provider, count) -> Text("${Provider.byId(provider).title}: $count") }
        if (usage.isEmpty()) Text(uiText(R.string.translation_usage_empty))
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingsIcon(Icons.Default.BugReport)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(uiText(R.string.translation_diagnostic))
            Text(uiText(R.string.translation_diagnostic_hint), style = MaterialTheme.typography.bodySmall)
        }
        Switch(s.diagnosticPreview, { v -> vm.prefs.updateFor(novelKey) { it.copy(diagnosticPreview = v) } })
    }
    SakuraTonalButton(onClick = { showLogs = !showLogs }, modifier = Modifier.fillMaxWidth()) { Text(if (showLogs) uiText(R.string.ui_154) else uiText(R.string.ui_155)) }
    if (showLogs) {
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        val text = logs.joinToString("\n") { "${fmt.format(Date(it.time))} ${it.level.letter}: ${it.message}" }
        if (logs.isEmpty()) Text(uiText(R.string.ui_156), style = MaterialTheme.typography.bodySmall)
        else {
            SelectionContainer {
                Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text(uiText(R.string.ui_093)) }
        }
    }
}
