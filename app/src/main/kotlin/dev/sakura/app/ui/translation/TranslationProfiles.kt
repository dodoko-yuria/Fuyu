package dev.sakura.app.ui.translation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ManageAccounts
import dev.sakura.app.ui.settings.SettingsLabel

import dev.sakura.app.ui.SakuraTonalButton

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.data.TranslationPrefs
import dev.sakura.app.ui.SakuraAlertDialog

@Composable
internal fun TranslationProfileControls(prefs: TranslationPrefs, novelKey: String?) {
    val profiles by prefs.profiles.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    SakuraTonalButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { SettingsLabel(Icons.Default.ManageAccounts) { Text(uiText(R.string.translation_profiles)) } }
    var assign by remember { mutableStateOf(false) }
    if (assign && novelKey != null) NovelProfileDialog(prefs, novelKey) { assign = false }
    if (open) {
        var name by remember { mutableStateOf("") }
        var removing by remember { mutableStateOf<String?>(null) }
        SakuraAlertDialog(onDismissRequest = { open = false }, title = { Text(uiText(R.string.translation_profiles)) }, text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                if (novelKey != null) TextButton(onClick = { open = false; assign = true }) { Text(uiText(R.string.translation_profile_novel_hint)) }
                OutlinedTextField(name, { name = it.take(80) }, label = { Text(uiText(R.string.translation_profile_name)) }, singleLine = true)
                TextButton(onClick = { prefs.saveProfile(name, novelKey); name = "" }, enabled = name.isNotBlank() && name.trim() !in profiles) { Text(uiText(R.string.translation_profile_save)) }
                profiles.keys.sorted().forEach { n ->
                    ListItem(headlineContent = { Text(n) }, supportingContent = { Text(profiles[n]?.prov?.title.orEmpty()) }, colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent), trailingContent = {
                        TextButton(onClick = { prefs.applyProfile(n, novelKey); open = false }) { Text(uiText(R.string.translation_profile_apply)) }
                    })
                    TextButton(onClick = { removing = n }) { Text(uiText(R.string.translation_profile_delete)) }
                }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text(uiText(R.string.translation_profile_done)) } })
        removing?.let { n ->
            SakuraAlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.translation_profile_delete)) }, text = { Text(n) }, confirmButton = { TextButton(onClick = { prefs.deleteProfile(n); removing = null }) { Text(uiText(R.string.translation_profile_delete)) } }, dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.translation_profile_done)) } })
        }
    }
}

@Composable
internal fun NovelProfileDialog(prefs: TranslationPrefs, key: String, close: () -> Unit) {
    val profiles by prefs.profiles.collectAsStateWithLifecycle()
    val assignments by prefs.assignments.collectAsStateWithLifecycle()
    dev.sakura.app.ui.settings.SettingsOptionDialog(uiText(R.string.translation_profiles), onDismiss = close) {
        Text(uiText(R.string.translation_profile_novel_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf<String?>(null).plus(profiles.keys.sorted()).forEach { name ->
            dev.sakura.app.ui.settings.SettingsRadioRow(name ?: uiText(R.string.translation_profile_novel), selected = assignments[key] == name) {
                prefs.assignProfile(key, name)
                close()
            }
        }
    }
}
