// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun PeriodicBackupSection(vm: MangaViewModel) {
    val service = vm.periodicBackup
    var settings by remember { mutableStateOf(service.settings()) }
    var enableAfterPick by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun configure(enabled: Boolean = settings.enabled, days: Int = settings.days, keep: Int = settings.keep) {
        try { service.configure(enabled, days, keep); settings = service.settings() }
        catch (_: Exception) { failed = true }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                service.selectTree(uri)
                settings = service.settings()
                if (enableAfterPick) configure(enabled = true)
            } catch (_: Exception) { failed = true }
        }
        enableAfterPick = false
    }
    SectionTitle(uiText(R.string.kt_periodic_backup))
    SettingsToggle(Icons.Default.Schedule, uiText(R.string.kt_periodic_backup), uiText(R.string.kt_periodic_hint), settings.enabled) {
        if (it && settings.tree == null) { enableAfterPick = true; picker.launch(null) }
        else configure(enabled = it)
    }
    ListItem(headlineContent = { Text(uiText(R.string.port_choose_folder)) },
        supportingContent = { Text(settings.tree?.let { android.net.Uri.parse(it).lastPathSegment } ?: uiText(R.string.kt_no_folder)) },
        leadingContent = { Icon(Icons.Default.Folder, null) }, modifier = Modifier.clickable { picker.launch(null) })
    ListItem(headlineContent = { Text(uiText(R.string.port_interval)) },
        supportingContent = { Text(uiText(R.string.update_hours, settings.days * 24)) },
        leadingContent = { Icon(Icons.Default.Timer, null) }, modifier = Modifier.clickable { dialog = "days" })
    ListItem(headlineContent = { Text(uiText(R.string.kt_backup_count)) }, supportingContent = { Text(settings.keep.toString()) },
        leadingContent = { Icon(Icons.Default.Inventory2, null) }, modifier = Modifier.clickable { dialog = "count" })
    if (settings.lastRun > 0) {
        val date = DateFormat.getDateTimeInstance().format(Date(settings.lastRun))
        Text(date + " · " + uiText(if (settings.lastSuccess) R.string.kt_backup_ok else R.string.kt_backup_failed),
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
    }
    TextButton(enabled = settings.tree != null && !working, onClick = {
        scope.launch {
            working = true
            val ok = service.run()
            settings = service.settings()
            failed = !ok
            working = false
        }
    }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.kt_backup_now)) }
    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (failed) FuyuAlertDialog(onDismissRequest = { failed = false }, title = { Text(uiText(R.string.kt_backup_failed)) },
        confirmButton = { TextButton(onClick = { failed = false }) { Text(uiText(R.string.action_close)) } })
    if (dialog.isNotEmpty()) FuyuAlertDialog(onDismissRequest = { dialog = "" },
        title = { Text(uiText(if (dialog == "days") R.string.port_interval else R.string.kt_backup_count)) },
        text = { Column {
            if (dialog == "days") listOf(1, 7, 30).forEach { day ->
                SettingsRadioRow(uiText(R.string.update_hours, day * 24), settings.days == day) {
                    configure(days = day); dialog = ""
                }
            } else (1..10).forEach { count ->
                SettingsRadioRow(count.toString(), settings.keep == count) { configure(keep = count); dialog = "" }
            }
        } }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_close)) } })
}
