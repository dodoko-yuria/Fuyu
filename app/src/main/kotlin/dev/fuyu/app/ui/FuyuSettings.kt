// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.*
import dev.fuyu.app.manga.MangaReaderMode
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.modeLabel
import dev.fuyu.app.uiText

private enum class SettingsPage { HUB, APPEARANCE, LIBRARY, READER, NETWORK }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuSettings(theme: AppThemePrefs, vm: MangaViewModel, bottomBar: @Composable () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.HUB) }
    if (page == SettingsPage.LIBRARY) {
        CategoryManageScreen(vm) { page = SettingsPage.HUB }
        return
    }
    BackHandler(enabled = page != SettingsPage.HUB) { page = SettingsPage.HUB }
    val title = when (page) {
        SettingsPage.HUB -> R.string.home_settings
        SettingsPage.APPEARANCE -> R.string.settings_appearance
        SettingsPage.LIBRARY -> R.string.library_categories
        SettingsPage.READER -> R.string.reader_defaults
        SettingsPage.NETWORK -> R.string.network_title
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(uiText(title)) }, navigationIcon = {
                if (page != SettingsPage.HUB) IconButton(onClick = { page = SettingsPage.HUB }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back))
                }
            })
        },
        bottomBar = { if (page == SettingsPage.HUB) bottomBar() },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            when (page) {
                SettingsPage.HUB -> {
                    SectionTitle(uiText(R.string.settings_interface))
                    SettingsLink(Icons.Default.Palette, R.string.settings_appearance, R.string.settings_appearance_summary) { page = SettingsPage.APPEARANCE }
                    SettingsLink(Icons.AutoMirrored.Filled.Label, R.string.home_library, R.string.settings_library_summary) { page = SettingsPage.LIBRARY }
                    SectionTitle(uiText(R.string.settings_reading))
                    SettingsLink(Icons.AutoMirrored.Filled.MenuBook, R.string.reader_defaults, R.string.settings_reader_summary) { page = SettingsPage.READER }
                    SectionTitle(uiText(R.string.settings_data))
                    SettingsLink(Icons.Default.Wifi, R.string.network_title, R.string.settings_network_summary) { page = SettingsPage.NETWORK }
                }
                SettingsPage.APPEARANCE -> AppearanceSettings(theme)
                SettingsPage.READER -> ReaderSettings(vm)
                SettingsPage.NETWORK -> FuyuNetworkSettings()
                SettingsPage.LIBRARY -> Unit
            }
        }
    }
}

@Composable
internal fun SectionTitle(label: String) {
    Text(label, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun SettingsLink(icon: ImageVector, title: Int, summary: Int, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(uiText(title)) }, supportingContent = { Text(uiText(summary)) },
        leadingContent = { Icon(icon, null) }, modifier = Modifier.clickable(onClick = onClick))
}

@Composable
private fun AppearanceSettings(theme: AppThemePrefs) {
    val context = LocalContext.current
    val mode by theme.mode.collectAsStateWithLifecycle()
    val dynamic by theme.materialYou.collectAsStateWithLifecycle()
    val accent by theme.accent.collectAsStateWithLifecycle()
    val schedule by theme.schedule.collectAsStateWithLifecycle()
    val day by theme.dayHour.collectAsStateWithLifecycle()
    val night by theme.nightHour.collectAsStateWithLifecycle()
    var language by remember { mutableStateOf(UiLanguage.selected(context)) }
    val languages = listOf("system" to uiText(R.string.language_system), "ru" to "Русский", "en" to "English")
    val themes = listOf(THEME_SYSTEM to uiText(R.string.theme_system), THEME_LIGHT to uiText(R.string.theme_light),
        THEME_DARK to uiText(R.string.theme_dark), THEME_AMOLED to uiText(R.string.theme_amoled))
    ChoiceSetting(Icons.Default.Language, uiText(R.string.language_title), language, languages) {
        language = it
        UiLanguage.select(context, it)
    }
    ChoiceSetting(Icons.Default.Palette, uiText(R.string.theme_title), mode, themes, theme::setMode)
    SwitchSetting(Icons.Default.Schedule, uiText(R.string.settings_schedule), schedule, theme::setSchedule)
    if (schedule) {
        HourSetting(uiText(R.string.settings_day_hour), day, theme::setDayHour)
        HourSetting(uiText(R.string.settings_night_hour), night, theme::setNightHour)
    }
    SwitchSetting(Icons.Default.ColorLens, uiText(R.string.material_you), dynamic, theme::setMaterialYou,
        enabled = android.os.Build.VERSION.SDK_INT >= 31)
    if (!dynamic || android.os.Build.VERSION.SDK_INT < 31) {
        SectionTitle(uiText(R.string.settings_accent))
        AccentSettings(accent, theme::setAccent)
    }
}

@Composable
private fun ReaderSettings(vm: MangaViewModel) {
    val reader by vm.state.collectAsStateWithLifecycle()
    val modes = MangaReaderMode.entries.map { it.name to modeLabel(it) }
    ChoiceSetting(Icons.AutoMirrored.Filled.MenuBook, uiText(R.string.reader_defaults), reader.mode.name, modes) { value ->
        MangaReaderMode.entries.find { it.name == value }?.let(vm::setMode)
    }
    SwitchSetting(Icons.Default.Crop, uiText(R.string.manga_trim), reader.crop, onChange = { vm.toggleCrop() })
}

@Composable
private fun ChoiceSetting(icon: ImageVector, title: String, current: String, choices: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(choices.firstOrNull { it.first == current }?.second.orEmpty()) },
        leadingContent = { Icon(icon, null) }, modifier = Modifier.clickable { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.forEach { (id, label) -> RadioChoice(label, current == id) { onSelect(id); open = false } }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text(uiText(R.string.action_close)) } })
}

@Composable
private fun SwitchSetting(icon: ImageVector, title: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    ListItem(headlineContent = { Text(title) }, leadingContent = { Icon(icon, null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) })
}

@Composable
private fun HourSetting(title: String, hour: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text("$title · %02d:00".format(hour), style = MaterialTheme.typography.bodyMedium)
        Slider(value = hour.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = 0f..23f, steps = 22)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentSettings(accent: Int, onChange: (Int) -> Unit) {
    val presets = listOf(DEFAULT_ACCENT, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(),
        0xFF43A047.toInt(), 0xFF00ACC1.toInt(), 0xFF8E24AA.toInt(), 0xFFEC407A.toInt())
    var custom by remember { mutableStateOf(false) }
    FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        presets.forEach { color ->
            Box(Modifier.size(40.dp).background(Color(color), CircleShape)
                .then(if (accent == color) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                .clickable { onChange(color) }, contentAlignment = Alignment.Center) {
                if (accent == color) Icon(Icons.Default.Check, null, tint = Color.White)
            }
        }
        Box(Modifier.size(40.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable { custom = true }, contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Edit, uiText(R.string.settings_custom_color))
        }
    }
    if (custom) {
        var input by remember { mutableStateOf("%06X".format(accent and 0xffffff)) }
        val value = input.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
        AlertDialog(onDismissRequest = { custom = false }, title = { Text(uiText(R.string.settings_custom_color)) },
            text = { OutlinedTextField(input, { input = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = value != null, onClick = {
                if (value != null) onChange(value or 0xff000000.toInt())
                custom = false
            }) { Text(uiText(R.string.action_save)) } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text(uiText(R.string.action_cancel)) } })
    }
}
