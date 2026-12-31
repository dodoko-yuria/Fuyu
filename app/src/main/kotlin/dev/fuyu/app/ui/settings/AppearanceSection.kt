package dev.fuyu.app.ui.settings

import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Reorder
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.ui.graphics.vector.ImageVector

import dev.fuyu.app.uiText
import dev.fuyu.app.ui.settingsAnchor
import dev.fuyu.app.ui.SectionTitle
import dev.fuyu.app.R

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.DEFAULT_ACCENT
import dev.fuyu.app.data.THEME_AMOLED
import dev.fuyu.app.data.THEME_DARK
import dev.fuyu.app.data.THEME_LIGHT
import dev.fuyu.app.data.THEME_SYSTEM

private val PRESETS = listOf(
    DEFAULT_ACCENT, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(),
    0xFF43A047.toInt(), 0xFF00ACC1.toInt(), 0xFF8E24AA.toInt(), 0xFFEC407A.toInt(),
)

/** Раздел «Оформление» на вкладке настроек: тема, Material You и свой акцентный цвет. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSection(prefs: AppThemePrefs) {
    val mode by prefs.mode.collectAsStateWithLifecycle()
    val materialYou by prefs.materialYou.collectAsStateWithLifecycle()
    val accent by prefs.accent.collectAsStateWithLifecycle()
    val canDynamic = Build.VERSION.SDK_INT >= 31
    val dynamicOn = materialYou && canDynamic
    var picker by remember { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val language = dev.fuyu.app.UiLanguage.selected(context)
    val startupPrefs = remember(context) { context.getSharedPreferences("fuyu_theme", android.content.Context.MODE_PRIVATE) }
    var startup by remember { mutableStateOf(startupPrefs.getString("startup", "history") ?: "history") }
    val languages = listOf("system" to uiText(R.string.language_system), "ru" to "Русский", "en" to "English")
    val starts = listOf("history" to R.string.ui_109, "library" to R.string.ui_205, "feed" to R.string.feed_title, "plugins" to R.string.ui_292, "settings" to R.string.ui_192, "last" to R.string.startup_last).map { it.first to uiText(it.second) }
    val themes = listOf(THEME_SYSTEM to uiText(R.string.ui_406), THEME_LIGHT to uiText(R.string.ui_407), THEME_DARK to uiText(R.string.ui_408), THEME_AMOLED to uiText(R.string.ui_409))
    AppearanceChoice(Icons.Default.Language, uiText(R.string.language_title), language, languages) { dev.fuyu.app.UiLanguage.select(context, it) }
    AppearanceChoice(Icons.Default.Home, uiText(R.string.startup_title), startup, starts) { startup = it; startupPrefs.edit().putString("startup", it).apply() }
    SectionTitle(uiText(R.string.ui_381))
    AppearanceChoice(Icons.Default.Palette, uiText(R.string.ui_405), mode, themes, onSelect = prefs::setMode)
    var orderOpen by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(uiText(R.string.main_tabs_order)) },
            leadingContent = { SettingsIcon(Icons.Default.Reorder) }, modifier = Modifier.settingsAnchor(R.string.main_tabs_order).clickable { orderOpen = true })
    if (orderOpen) MainTabOrderDialog(prefs) { orderOpen = false }
    val schedule by prefs.schedule.collectAsStateWithLifecycle()
    val dayHour by prefs.dayHour.collectAsStateWithLifecycle()
    val nightHour by prefs.nightHour.collectAsStateWithLifecycle()
    ListItem(headlineContent = { Text(uiText(R.string.theme_schedule)) },
            leadingContent = { SettingsIcon(Icons.Default.Schedule) }, trailingContent = { Switch(schedule, prefs::setSchedule) }, modifier = Modifier.settingsAnchor(R.string.theme_schedule))
    if (schedule) {
        SettingsLabel(Icons.Default.LightMode, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.theme_day_hour, dayHour)) }
        androidx.compose.material3.Slider(dayHour.toFloat(), { prefs.setDayHour(it.toInt()) }, valueRange = 0f..23f, steps = 22, modifier = Modifier.padding(horizontal = 16.dp))
        SettingsLabel(Icons.Default.DarkMode, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.theme_night_hour, nightHour)) }
        androidx.compose.material3.Slider(nightHour.toFloat(), { prefs.setNightHour(it.toInt()) }, valueRange = 0f..23f, steps = 22, modifier = Modifier.padding(horizontal = 16.dp))
    }
    ListItem(
        headlineContent = { Text("Material You") },
        leadingContent = { SettingsIcon(Icons.Default.ColorLens) },
        supportingContent = {
            Text(if (canDynamic) uiText(R.string.ui_410) else uiText(R.string.ui_411))
        },
        trailingContent = { Switch(checked = dynamicOn, onCheckedChange = null, enabled = canDynamic) },
        modifier = Modifier.clickable(enabled = canDynamic) { prefs.setMaterialYou(!materialYou) },
    )
    if (!dynamicOn) {
        SettingsLabel(Icons.Default.Palette, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Text(uiText(R.string.ui_412), style = MaterialTheme.typography.bodyLarge) }
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PRESETS.forEach { c -> AccentDot(Color(c), selected = accent == c) { prefs.setAccent(c) } }
            // Свой цвет: подсвечивается, если текущий акцент не из готовых.
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (accent !in PRESETS) Color(accent) else MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        if (accent !in PRESETS) 3.dp else 1.dp,
                        if (accent !in PRESETS) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    )
                    .clickable { picker = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Edit, uiText(R.string.ui_376), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    if (picker) ColorPickerDialog(initial = accent, onDismiss = { picker = false }, onPick = { prefs.setAccent(it or 0xFF000000.toInt()); picker = false })
}

@Composable
private fun AccentDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(color)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = Color.White)
    }
}

@Composable
private fun AppearanceChoice(
    icon: ImageVector,
    title: String,
    current: String,
    items: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { SettingsIcon(icon) },
        supportingContent = { Text(items.firstOrNull { it.first == current }?.second.orEmpty()) },
        modifier = Modifier.settingsAnchor(title).clickable(onClick = { open = true }),
    )
    if (open) SettingsRadioDialog(
        title = title,
        choices = items.map { it.second },
        selected = items.indexOfFirst { it.first == current },
        onDismiss = { open = false },
        onSelect = { index -> onSelect(items[index].first) },
    )
}
