package dev.sakura.app.ui.settings

import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Subject
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.ui.library.CategoryManageScreen
import dev.sakura.plugin.AppLog
import org.koin.androidx.compose.koinViewModel

@Composable
fun AppearancePage(onBack: () -> Unit, vm: ThemeViewModel = koinViewModel()) {
    SettingsScaffold(uiText(R.string.ui_381), onBack) { AppearanceSection(vm.prefs) }
}

@Composable
fun LibraryPage(onBack: () -> Unit) {
    CategoryManageScreen(onDismiss = onBack)
}

@Composable
fun BackupPage(onBack: () -> Unit, vm: BackupViewModel = koinViewModel()) {
    SettingsScaffold(uiText(R.string.ui_323), onBack) { BackupSection(vm) }
}

/** Переключатели ведения журнала и вход в журнал приложения и журнал сети. */
@Composable
fun LogsPage(onBack: () -> Unit, onAppLog: () -> Unit, onNetLog: () -> Unit, onCrashLog: () -> Unit) {
    val enabled by AppLog.enabledFlow.collectAsStateWithLifecycle()
    val verbose by AppLog.verboseFlow.collectAsStateWithLifecycle()
    val toFile by AppLog.toFileFlow.collectAsStateWithLifecycle()
    SettingsScaffold(uiText(R.string.ui_382), onBack) {
        SwitchRow(Icons.Default.BugReport, uiText(R.string.ui_383), uiText(R.string.ui_384), enabled, true) { AppLog.setEnabled(it) }
        SwitchRow(Icons.Default.Subject, uiText(R.string.ui_385), uiText(R.string.ui_386), verbose, enabled) { AppLog.setVerbose(it) }
        SwitchRow(Icons.Default.Save, uiText(R.string.ui_387), uiText(R.string.ui_388), toFile, enabled) { AppLog.setToFile(it) }
        ListItem(
            headlineContent = { Text(uiText(R.string.ui_389)) },
            supportingContent = { Text(uiText(R.string.ui_390)) },
            leadingContent = { SettingsIcon(Icons.Default.Description) },
            modifier = Modifier.clickable(onClick = onAppLog),
        )
        ListItem(
            headlineContent = { Text(uiText(R.string.ui_091)) },
            supportingContent = { Text(uiText(R.string.ui_391)) },
            leadingContent = { SettingsIcon(Icons.Default.Wifi) },
            modifier = Modifier.clickable(onClick = onNetLog),
        )
        ListItem(headlineContent = { Text(uiText(R.string.crash_log)) },
            supportingContent = { Text(uiText(R.string.crash_log_hint)) },
            leadingContent = { SettingsIcon(Icons.Default.Warning) },
            modifier = Modifier.clickable(onClick = onCrashLog))
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { SettingsIcon(icon, enabled) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
    )
}
