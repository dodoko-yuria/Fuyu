package dev.sakura.app.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Pending
import androidx.compose.material.icons.filled.History

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.BackupGroup
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.uiText
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupSection(vm: BackupViewModel) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val recovery by vm.recovery.collectAsStateWithLifecycle()
    val pendingExports by vm.pendingExports.collectAsStateWithLifecycle()
    var retryExportId by rememberSaveable { mutableStateOf<String?>(null) }
    val retryExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = retryExportId
        retryExportId = null
        if (uri != null && id != null) vm.savePending(id, uri)
    }
    val ctx = LocalContext.current
    var exportOpen by rememberSaveable { mutableStateOf(false) }
    // Persist IDs across the Android document picker / activity recreation.
    var exportIds by rememberSaveable { mutableStateOf<List<String>>(BackupGroup.entries.map { it.id }) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.export(uri, BackupGroup.entries.filter { it.id in exportIds }.toSet())
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.preview(uri)
    }

    SectionTitle(uiText(R.string.ui_323))
    ListItem(headlineContent = { Text(uiText(R.string.ui_324)) },
            leadingContent = { SettingsIcon(Icons.Default.Backup) },
        supportingContent = { Text(uiText(R.string.backup_select_hint)) },
        modifier = Modifier.clickable(enabled = !ui.busy && !ui.restored) { exportOpen = true })
    ListItem(headlineContent = { Text(uiText(R.string.ui_326)) },
            leadingContent = { SettingsIcon(Icons.Default.Restore) },
        supportingContent = { Text(uiText(R.string.backup_preview_hint)) },
        modifier = Modifier.clickable(enabled = !ui.busy && !ui.restored) { open.launch(arrayOf("application/zip", "application/octet-stream")) })
    pendingExports.forEach { pending ->
        ListItem(headlineContent = { Text(uiText(R.string.backup_export_pending)) },
            leadingContent = { SettingsIcon(Icons.Default.Pending) },
            supportingContent = { Text(pending.name) },
            modifier = Modifier.clickable(enabled = !ui.busy) {
                retryExportId = pending.id
                retryExport.launch(pending.name.removeSuffix(".pending"))
            })
    }
    ListItem(headlineContent = { Text(uiText(R.string.recovery_title)) },
            leadingContent = { SettingsIcon(Icons.Default.History) },
        modifier = Modifier.clickable(enabled = !ui.busy && !ui.restored) { vm.findRecovery() })
    if (recovery.isNotEmpty()) {
        SakuraAlertDialog(onDismissRequest = vm::closeRecovery,
            title = { Text(uiText(R.string.recovery_title)) },
            text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                recovery.forEach { candidate ->
                    val label = when (candidate.component) {
                        "library.json" -> R.string.ui_205
                        "history.json" -> R.string.ui_109
                        "positions.json" -> R.string.recovery_positions
                        "bookmarks.json" -> R.string.ui_283
                        "overrides.json" -> R.string.recovery_overrides
                        "categories.json" -> R.string.ui_207
                        "reading_stats.json" -> R.string.backup_group_statistics
                        "operation_history.json" -> R.string.recovery_operations
                        "library_updates.json" -> R.string.feed_updates
                        else -> R.string.recovery_title
                    }
                    ListItem(headlineContent = { Text(uiText(label)) },
                        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        supportingContent = { Text(DateFormat.getDateTimeInstance().format(Date(candidate.time))) },
                        modifier = Modifier.clickable { vm.recover(candidate.id) })
                }
            } },
            confirmButton = { TextButton(onClick = vm::closeRecovery) { Text(uiText(R.string.ui_103)) } })
    }
    when {
        ui.busy -> Text(uiText(R.string.ui_328), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        ui.message != null -> Text(ui.message.orEmpty(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (exportOpen) {
        var chosen by remember { mutableStateOf(BackupGroup.entries.filter { it.id in exportIds }.toSet()) }
        SakuraAlertDialog(onDismissRequest = { exportOpen = false },
            title = { Text(uiText(R.string.backup_select_title)) },
            text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(uiText(R.string.backup_exclusions), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
                BackupGroup.entries.forEach { group -> BackupGroupRow(group, group in chosen, null) { enabled ->
                    chosen = if (enabled) chosen + group else chosen - group
                } }
            } },
            confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = {
                exportIds = ArrayList(chosen.map { it.id })
                exportOpen = false
                create.launch("sakura-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".zip")
            }) { Text(uiText(R.string.library_action_ok)) } },
            dismissButton = { TextButton(onClick = { exportOpen = false }) { Text(uiText(R.string.ui_103)) } })
    }
    ui.preview?.let { preview ->
        var chosen by remember(preview) { mutableStateOf(preview.counts.keys.toSet()) }
        SakuraAlertDialog(onDismissRequest = vm::cancelPreview,
            title = { Text(uiText(R.string.backup_preview_title)) },
            text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                val date = preview.created?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: uiText(R.string.backup_date_unknown)
                Text(uiText(R.string.backup_created, date))
                Text(uiText(R.string.backup_files, preview.files), style = MaterialTheme.typography.bodySmall)
                Text(uiText(R.string.backup_restore_warning), style = MaterialTheme.typography.bodySmall)
                BackupGroup.entries.filter { it in preview.counts }.forEach { group ->
                    BackupGroupRow(group, group in chosen, preview.counts[group]) { enabled ->
                        chosen = if (enabled) chosen + group else chosen - group
                    }
                }
                preview.invalid.forEach { (group, reason) ->
                    dev.sakura.app.ui.SakuraCheckRow(uiText(group.label), false, enabled = false, supporting = reason, onChange = {})
                }
                ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { vm.restore(chosen) }) { Text(uiText(R.string.library_action_ok)) } },
            dismissButton = { TextButton(onClick = vm::cancelPreview) { Text(uiText(R.string.ui_103)) } })
    }
    if (ui.restored) {
        SakuraAlertDialog(onDismissRequest = {},
            title = { Text(uiText(R.string.backup_ready)) },
            text = { Text(uiText(R.string.backup_restart_hint)) },
            confirmButton = { TextButton(onClick = { restartApp(ctx) }) { Text(uiText(R.string.ui_334)) } })
    }
}

@Composable
private fun BackupGroupRow(group: BackupGroup, selected: Boolean, count: Int?, change: (Boolean) -> Unit) {
    dev.sakura.app.ui.SakuraCheckRow(uiText(group.label), selected,
        supporting = count?.let { uiText(R.string.backup_group_files, it) }, onChange = change)
}

private fun restartApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    context.startActivity(Intent.makeRestartActivityTask(launch.component))
    Runtime.getRuntime().exit(0)
}
