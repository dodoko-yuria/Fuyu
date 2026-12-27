// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

@Composable
internal fun SourceSettingsDialog(source: ParserMangaSource, vm: MangaViewModel, onDismiss: () -> Unit) {
    val keys = remember(source) { runCatching { vm.sourceConfigKeys(source) }.getOrDefault(emptyList()) }
    val values = remember(source, keys) {
        mutableStateMapOf<String, Any>().apply {
            keys.forEach { key -> vm.sourceConfigValue(source, key)?.let { put(key.key, it) } }
        }
    }
    FuyuAlertDialog(onDismissRequest = onDismiss, title = { Text(source.title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (keys.isEmpty()) Text(uiText(R.string.source_settings_empty))
            keys.forEach { key ->
                val label = when (key) {
                    is ConfigKey.Domain -> uiText(R.string.source_setting_domain)
                    is ConfigKey.UserAgent -> uiText(R.string.source_setting_agent)
                    is ConfigKey.PreferredImageServer -> uiText(R.string.source_setting_server)
                    is ConfigKey.SplitByTranslations -> uiText(R.string.source_setting_translations)
                    is ConfigKey.InterceptCloudflare -> uiText(R.string.source_setting_cloudflare)
                    is ConfigKey.ShowSuspiciousContent -> uiText(R.string.source_setting_content)
                    is ConfigKey.DisableUpdateChecking -> uiText(R.string.source_setting_updates)
                    else -> key.key
                }
                when (key) {
                    is ConfigKey.Domain -> {
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        key.presetValues.forEach { domain ->
                            SettingsRadioRow(domain, values[key.key] == domain) { values[key.key] = domain }
                        }
                    }
                    is ConfigKey.PreferredImageServer -> {
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        key.presetValues.forEach { (name, value) ->
                            if (name != null && value != null) SettingsRadioRow(name, values[key.key] == value) { values[key.key] = value }
                        }
                    }
                    else -> when (key.defaultValue) {
                        is Boolean -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f))
                            Switch(checked = values[key.key] as? Boolean ?: false, onCheckedChange = { values[key.key] = it })
                        }
                        is String -> OutlinedTextField(
                            value = values[key.key] as? String ?: "",
                            onValueChange = { if (it.length <= 512) values[key.key] = it },
                            label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = keys.isNotEmpty(), onClick = { vm.saveSourceConfig(source, keys, values.toMap()); onDismiss() }) {
            Text(uiText(R.string.network_save))
        }
    }, dismissButton = {
        Row {
            if (keys.isNotEmpty()) TextButton(onClick = { vm.resetSourceConfig(source, keys); onDismiss() }) {
                Text(uiText(R.string.settings_reset))
            }
            TextButton(onClick = onDismiss) { Text(uiText(R.string.action_cancel)) }
        }
    })
}
