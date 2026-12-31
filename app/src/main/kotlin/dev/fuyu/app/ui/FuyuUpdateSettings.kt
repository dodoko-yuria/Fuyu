// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.ui.settings.SettingsRadioDialog
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText

private val updateIntervals = listOf(0, -1, 6, 12, 24, 48, 72, 168)
private fun intervalTitle(hours: Int) = when (hours) {
    0 -> uiText(R.string.update_off)
    -1 -> uiText(R.string.update_startup)
    else -> uiText(R.string.update_hours, hours)
}

@Composable
internal fun UpdateSettingsPage(vm: MangaViewModel, onBack: () -> Unit) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val enabledSources by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    var autoSources by remember { mutableStateOf(false) }
    var autoCategories by remember { mutableStateOf(false) }
    var schedule by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var constraints by remember { mutableStateOf(false) }
    var excluded by remember { mutableStateOf("") }
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.setReaderPreferences(vm.readerPreferences.value.copy(updateNotifications = false))
    }
    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    fun setHours(hours: Int) {
        vm.setReaderPreferences(prefs.copy(updateHours = hours))
        if (hours != 0 && prefs.updateNotifications) requestNotifications()
    }
    val restrictionNames = listOfNotNull(
        uiText(R.string.update_wifi).takeIf { prefs.updateWifi },
        uiText(R.string.update_unmetered).takeIf { prefs.updateUnmetered },
        uiText(R.string.update_charging).takeIf { prefs.updateCharging },
    )
    val categoryChoices = categories.categories.filterNot { it.system }.map { it.id to it.title() }
    val sourceChoices = vm.sources.map { it.name to it.title }
    SettingsScaffold(uiText(R.string.port_updates), onBack) {
        SectionTitle(uiText(R.string.port_auto_updates))
        ListItem(headlineContent = { Text(uiText(R.string.port_interval)) },
            leadingContent = { SettingsIcon(Icons.Default.Schedule) },
            supportingContent = { Text(intervalTitle(prefs.updateHours)) },
            modifier = Modifier.settingsAnchor(R.string.port_interval).clickable { schedule = true })
        ListItem(headlineContent = { Text(uiText(R.string.port_constraints)) },
            leadingContent = { SettingsIcon(Icons.Default.Tune) },
            supportingContent = { Text(restrictionNames.joinToString(", ").ifBlank { uiText(R.string.port_no_constraints) }) },
            modifier = Modifier.settingsAnchor(R.string.port_constraints).clickable { constraints = true })
        SettingsToggle(Icons.Default.Description, uiText(R.string.update_metadata), uiText(R.string.port_metadata_hint),
            prefs.updateMetadata) { vm.setReaderPreferences(prefs.copy(updateMetadata = it)) }
        SettingsToggle(Icons.Default.Notifications, uiText(R.string.update_notifications), uiText(R.string.port_notifications_hint),
            prefs.updateNotifications) {
            vm.setReaderPreferences(prefs.copy(updateNotifications = it))
            if (it) requestNotifications()
        }
        SectionTitle(uiText(R.string.kt_auto_download))
        SettingsToggle(Icons.Default.Download, uiText(R.string.kt_auto_download), uiText(R.string.kt_auto_download_hint),
            prefs.autoDownload) { vm.setReaderPreferences(prefs.copy(autoDownload = it)) }
        if (prefs.autoDownload) {
            SettingsToggle(Icons.Default.Wifi, uiText(R.string.update_unmetered), null, prefs.autoUnmetered) {
                vm.setReaderPreferences(prefs.copy(autoUnmetered = it))
            }
            Text(uiText(R.string.kt_min_free, prefs.autoMinFreeMb), Modifier.padding(horizontal = 16.dp))
            Slider(prefs.autoMinFreeMb.toFloat(), { vm.setReaderPreferences(prefs.copy(autoMinFreeMb = it.toInt())) },
                valueRange = 100f..10240f, modifier = Modifier.padding(horizontal = 16.dp))
            ListItem(headlineContent = { Text(uiText(R.string.update_sources)) },
                supportingContent = { Text(prefs.autoSources.mapNotNull { name -> vm.sources.find { it.name == name }?.title }
                    .joinToString(", ").ifBlank { uiText(R.string.kt_all_enabled) }) },
                modifier = Modifier.clickable { autoSources = true })
            ListItem(headlineContent = { Text(uiText(R.string.update_categories)) },
                supportingContent = { Text(categoryChoices.filter { it.first in prefs.autoCategories }
                    .joinToString(", ") { it.second }.ifBlank { uiText(R.string.kt_all_enabled) }) },
                modifier = Modifier.clickable { autoCategories = true })
        }
        SectionTitle(uiText(R.string.port_update_filters))
        SettingsToggle(Icons.Default.CheckCircle, uiText(R.string.port_skip_completed), uiText(R.string.port_skip_completed_hint),
            prefs.skipCompleted) { vm.setReaderPreferences(prefs.copy(skipCompleted = it)) }
        SettingsToggle(Icons.Default.DoneAll, uiText(R.string.update_skip_read), uiText(R.string.port_skip_read_hint),
            prefs.skipRead) { vm.setReaderPreferences(prefs.copy(skipRead = it)) }
        for ((key, title, icon, choices, selected) in listOf(
            ExcludedRow("categories", R.string.update_categories, Icons.AutoMirrored.Filled.Label, categoryChoices, prefs.excludedCategories),
            ExcludedRow("sources", R.string.update_sources, Icons.Default.Extension, sourceChoices, prefs.excludedSources),
        )) {
            ListItem(headlineContent = { Text(uiText(title)) }, leadingContent = { SettingsIcon(icon) },
                supportingContent = { Text(choices.filter { it.first in selected }.joinToString(", ") { it.second }
                    .ifBlank { uiText(R.string.port_no_constraints) }) },
                modifier = Modifier.clickable { excluded = key })
        }
        Text(uiText(R.string.port_schedule_hint), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (schedule) SettingsRadioDialog(uiText(R.string.port_auto_updates), updateIntervals.map(::intervalTitle) +
        uiText(R.string.update_custom_hours), updateIntervals.indexOf(prefs.updateHours), { schedule = false }, onSelect = {
        if (it == updateIntervals.size) custom = true else setHours(updateIntervals[it])
    })
    if (custom) {
        var value by remember { mutableStateOf(prefs.updateHours.takeIf { it > 0 }?.toString() ?: "24") }
        val hours = value.toIntOrNull()?.takeIf { it in 1..720 }
        FuyuAlertDialog(onDismissRequest = { custom = false }, title = { Text(uiText(R.string.update_custom_hours)) },
            text = { OutlinedTextField(value, { if (it.length <= 3 && it.all(Char::isDigit)) value = it },
                isError = hours == null, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(enabled = hours != null, onClick = { hours?.let(::setHours); custom = false }) {
                Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (constraints) {
        var wifi by remember { mutableStateOf(prefs.updateWifi) }
        var unlimited by remember { mutableStateOf(prefs.updateUnmetered) }
        var charging by remember { mutableStateOf(prefs.updateCharging) }
        FuyuAlertDialog(onDismissRequest = { constraints = false }, title = { Text(uiText(R.string.port_constraints)) },
            text = { Column {
                CheckSetting(uiText(R.string.update_wifi), wifi) { wifi = it }
                CheckSetting(uiText(R.string.update_unmetered), unlimited) { unlimited = it }
                CheckSetting(uiText(R.string.update_charging), charging) { charging = it }
            } },
            confirmButton = { TextButton(onClick = {
                vm.setReaderPreferences(prefs.copy(updateWifi = wifi, updateUnmetered = unlimited, updateCharging = charging))
                constraints = false
            }) { Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = { constraints = false }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (autoSources) {
        ChoiceSetDialog(uiText(R.string.update_sources), sourceChoices.filter { it.first in enabledSources },
            prefs.autoSources, { autoSources = false }) { selected ->
            vm.setReaderPreferences(prefs.copy(autoSources = selected)); autoSources = false
        }
    }
    if (autoCategories) {
        ChoiceSetDialog(uiText(R.string.update_categories), categoryChoices,
            prefs.autoCategories, { autoCategories = false }) { selected ->
            vm.setReaderPreferences(prefs.copy(autoCategories = selected)); autoCategories = false
        }
    }
    if (excluded.isNotEmpty()) {
        val sources = excluded == "sources"
        ChoiceSetDialog(uiText(if (sources) R.string.update_sources else R.string.update_categories),
            if (sources) sourceChoices else categoryChoices, if (sources) prefs.excludedSources else prefs.excludedCategories,
            { excluded = "" }) { selected ->
            vm.setReaderPreferences(if (sources) prefs.copy(excludedSources = selected) else prefs.copy(excludedCategories = selected))
        }
    }
}

private data class ExcludedRow(val key: String, val title: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val choices: List<Pair<String, String>>, val selected: Set<String>)

@Composable
internal fun CheckSetting(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(label) }, leadingContent = { Checkbox(checked, onCheckedChange = null) },
        modifier = Modifier.fillMaxWidth().clickable { change(!checked) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
}
