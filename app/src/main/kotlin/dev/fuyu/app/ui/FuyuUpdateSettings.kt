// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText

@Composable
internal fun UpdateSettingsPage(vm: MangaViewModel, onBack: () -> Unit) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    var schedule by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var excluded by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun setHours(hours: Int) {
        vm.setReaderPreferences(prefs.copy(updateHours = hours))
        if (hours != 0 && prefs.updateNotifications && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    SettingsScaffold(uiText(R.string.update_settings), onBack) {
        ListItem(headlineContent = { Text(uiText(R.string.update_schedule)) }, supportingContent = {
            Text(when (prefs.updateHours) {
                0 -> uiText(R.string.update_off)
                -1 -> uiText(R.string.update_startup)
                else -> uiText(R.string.update_hours, prefs.updateHours)
            })
        }, modifier = Modifier.clickable { schedule = true })
        ReaderSwitch(R.string.update_wifi, prefs.updateWifi) { vm.setReaderPreferences(prefs.copy(updateWifi = it)) }
        ReaderSwitch(R.string.update_unmetered, prefs.updateUnmetered) { vm.setReaderPreferences(prefs.copy(updateUnmetered = it)) }
        ReaderSwitch(R.string.update_charging, prefs.updateCharging) { vm.setReaderPreferences(prefs.copy(updateCharging = it)) }
        ReaderSwitch(R.string.update_notifications, prefs.updateNotifications) {
            vm.setReaderPreferences(prefs.copy(updateNotifications = it))
            if (it && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ReaderSwitch(R.string.update_skip_read, prefs.skipRead) { vm.setReaderPreferences(prefs.copy(skipRead = it)) }
        ReaderSwitch(R.string.update_metadata, prefs.updateMetadata) { vm.setReaderPreferences(prefs.copy(updateMetadata = it)) }
        ListItem(headlineContent = { Text(uiText(R.string.update_sources)) }, modifier = Modifier.clickable { excluded = "sources" })
        ListItem(headlineContent = { Text(uiText(R.string.update_categories)) }, modifier = Modifier.clickable { excluded = "categories" })
    }
    if (schedule) FuyuAlertDialog(onDismissRequest = { schedule = false }, title = { Text(uiText(R.string.update_schedule)) },
        text = { Column {
            listOf(0, -1, 6, 12, 24, 48, 168).forEach { hours ->
                SettingsRadioRow(when (hours) {
                    0 -> uiText(R.string.update_off)
                    -1 -> uiText(R.string.update_startup)
                    else -> uiText(R.string.update_hours, hours)
                }, prefs.updateHours == hours) { setHours(hours); schedule = false }
            }
            TextButton(onClick = { schedule = false; custom = true }) { Text(uiText(R.string.update_custom_hours)) }
        } }, confirmButton = { TextButton(onClick = { schedule = false }) { Text(uiText(R.string.action_close)) } })
    if (custom) {
        var value by remember { mutableStateOf(prefs.updateHours.takeIf { it > 0 }?.toString() ?: "24") }
        val hours = value.toIntOrNull()?.takeIf { it in 1..720 }
        FuyuAlertDialog(onDismissRequest = { custom = false }, title = { Text(uiText(R.string.update_custom_hours)) },
            text = { OutlinedTextField(value, { if (it.length <= 3 && it.all(Char::isDigit)) value = it },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(enabled = hours != null, onClick = {
                setHours(hours!!); custom = false
            }) { Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (excluded.isNotEmpty()) {
        val sources = excluded == "sources"
        val initial = if (sources) prefs.excludedSources else prefs.excludedCategories
        var selected by remember(excluded) { mutableStateOf(initial) }
        var query by remember { mutableStateOf("") }
        val choices = if (sources) vm.sources.map { it.name to it.title }
            else categories.categories.map { it.id to it.title() }
        FuyuAlertDialog(onDismissRequest = { excluded = "" }, title = { Text(uiText(if (sources) R.string.update_sources else R.string.update_categories)) },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(query, { query = it }, label = { Text(uiText(R.string.action_search)) })
                choices.filter { it.second.contains(query, true) }.forEach { (id, name) ->
                    Row(Modifier.fillMaxWidth().clickable { selected = if (id in selected) selected - id else selected + id },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(id in selected, onCheckedChange = null); Text(name, Modifier.padding(8.dp))
                    }
                }
            } }, confirmButton = { TextButton(onClick = {
                vm.setReaderPreferences(if (sources) prefs.copy(excludedSources = selected) else prefs.copy(excludedCategories = selected))
                excluded = ""
            }) { Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = { excluded = "" }) { Text(uiText(R.string.action_cancel)) } })
    }
}
