// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

@Composable
internal fun SourceSettingsPage(source: ParserMangaSource, vm: MangaViewModel, onBack: () -> Unit, onOpenWeb: (String) -> Unit) {
    val context = LocalContext.current
    val enabled by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val health by vm.sourceSelection.health.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val keys = remember(source) { runCatching { vm.sourceConfigKeys(source) }.getOrDefault(emptyList()) }
    var revision by remember(source) { mutableIntStateOf(0) }
    val domain = remember(source, revision) { runCatching { vm.sourceDomain(source) }.getOrDefault("") }
    val authUrl = remember(source, revision) { runCatching { vm.sourceAuthUrl(source) }.getOrNull() }
    var username by remember(source) { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SourceHealth?>(null) }
    val domainKey = keys.filterIsInstance<ConfigKey.Domain>().firstOrNull()
    fun save(key: ConfigKey<*>, value: Any) {
        vm.saveSourceConfig(source, listOf(key), mapOf(key.key to value))
        revision++
    }
    LaunchedEffect(source, revision, enabled) {
        username = null
        if (source.name in enabled && authUrl != null) {
            try { username = vm.sourceUsername(source) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { username = null }
        }
    }
    SettingsScaffold(source.title, onBack) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText(R.string.kt_enable_source), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(source.name in enabled, { vm.enableSource(source.name, it) })
        }
        HorizontalDivider()
        if (domainKey != null) {
            Text(uiText(R.string.source_setting_domain), Modifier.padding(start = 16.dp, top = 16.dp), style = MaterialTheme.typography.titleMedium)
            Text(domain, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            domainKey.presetValues.distinct().forEach { host ->
                SettingsRadioRow(host, domain == host) { save(domainKey, host) }
            }
            SettingsRadioRow(uiText(R.string.kt_custom_domain), domain !in domainKey.presetValues) {
                draft = domain; dialog = "domain"
            }
            TextButton(onClick = { vm.resetSourceConfig(source, listOf(domainKey)); revision++ },
                modifier = Modifier.padding(horizontal = 16.dp)) { Text(uiText(R.string.kt_default_domain)) }
        }
        keys.filterNot { it is ConfigKey.Domain }.forEach { key ->
            val value = remember(source, key, revision) { vm.sourceConfigValue(source, key) }
            val label = when (key) {
                is ConfigKey.UserAgent -> uiText(R.string.source_setting_agent)
                is ConfigKey.PreferredImageServer -> uiText(R.string.source_setting_server)
                is ConfigKey.SplitByTranslations -> uiText(R.string.source_setting_translations)
                is ConfigKey.InterceptCloudflare -> uiText(R.string.source_setting_cloudflare)
                is ConfigKey.ShowSuspiciousContent -> uiText(R.string.source_setting_content)
                is ConfigKey.DisableUpdateChecking -> uiText(R.string.source_setting_updates)
                else -> key.key
            }
            when (key) {
                is ConfigKey.PreferredImageServer -> {
                    Text(label, Modifier.padding(start = 16.dp, top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    key.presetValues.forEach { (name, server) -> if (name != null && server != null) SettingsRadioRow(name, value == server) { save(key, server) } }
                }
                else -> when (key.defaultValue) {
                    is Boolean -> Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        Switch(value as? Boolean ?: false, { save(key, it) })
                    }
                    is String -> TextButton(onClick = { draft = value as? String ?: ""; dialog = "key:" + key.key },
                        modifier = Modifier.padding(horizontal = 16.dp)) { Text(label) }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp))
        if (authUrl != null) ListItem(
            headlineContent = { Text(uiText(R.string.kt_sign_in)) },
            supportingContent = { Text(username ?: uiText(R.string.kt_sign_in_hint)) },
            leadingContent = { Icon(Icons.Default.Login, null) },
            modifier = Modifier.clickable(enabled = source.name in enabled) { onOpenWeb(authUrl) })
        ListItem(headlineContent = { Text(uiText(R.string.manga_open_site)) },
            leadingContent = { Icon(Icons.Default.Public, null) },
            modifier = Modifier.clickable(enabled = source.name in enabled && domain.isNotBlank()) { onOpenWeb("https://$domain/") })
        ListItem(headlineContent = { Text(uiText(R.string.kt_clear_cookies)) },
            leadingContent = { Icon(Icons.Default.Delete, null) },
            modifier = Modifier.clickable(enabled = domain.isNotBlank()) { dialog = "cookies" })
        ListItem(headlineContent = { Text(uiText(R.string.kt_check_source)) },
            supportingContent = { (result ?: health[source.name]?.result)?.let { Text(healthLabel(it)) } },
            leadingContent = { Icon(Icons.Default.NetworkCheck, null) },
            modifier = Modifier.clickable(enabled = !busy && source.name in enabled) {
                scope.launch { busy = true; try { result = vm.probeSource(source) } finally { busy = false } }
            })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (keys.isNotEmpty()) TextButton(onClick = { dialog = "reset" }, modifier = Modifier.padding(16.dp)) {
            Text(uiText(R.string.settings_reset))
        }
    }
    if (dialog == "domain" || dialog.startsWith("key:")) {
        val key = if (dialog == "domain") domainKey else keys.find { it.key == dialog.removePrefix("key:") }
        val valid = if (dialog == "domain") normalizeSourceDomain(draft) != null else draft.isNotBlank() && draft.length <= 512
        FuyuAlertDialog(onDismissRequest = { dialog = "" }, title = {
            Text(uiText(if (dialog == "domain") R.string.kt_custom_domain else R.string.source_setting_agent))
        }, text = {
            OutlinedTextField(draft, { if (it.length <= 512) draft = it }, singleLine = true,
                isError = draft.isNotBlank() && !valid, modifier = Modifier.fillMaxWidth(),
                supportingText = { if (dialog == "domain") Text(uiText(R.string.kt_domain_hint)) })
        }, confirmButton = {
            TextButton(enabled = valid && key != null, onClick = {
                if (key != null) save(key, if (dialog == "domain") normalizeSourceDomain(draft)!! else draft.trim())
                dialog = ""
            }) { Text(uiText(R.string.network_save)) }
        }, dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })
    } else if (dialog == "cookies" || dialog == "reset") {
        FuyuAlertDialog(onDismissRequest = { dialog = "" },
            title = { Text(uiText(if (dialog == "cookies") R.string.kt_clear_cookies else R.string.settings_reset)) },
            text = { if (dialog == "cookies") Text(uiText(R.string.kt_cookie_warning, domain)) },
            confirmButton = { TextButton(onClick = {
                val action = dialog; dialog = ""
                if (action == "reset") { vm.resetSourceConfig(source, keys); revision++ }
                else scope.launch {
                    vm.clearSourceSession(source)
                    SourceCookies(context).clear(domain)
                    username = null; revision++
                }
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })
    }
}

@Composable
private fun healthLabel(value: SourceHealth): String = uiText(when (value) {
    SourceHealth.AVAILABLE -> R.string.kt_available
    SourceHealth.OFFLINE -> R.string.kt_offline
    SourceHealth.LOGIN -> R.string.kt_login_required
    SourceHealth.TEMPORARY_ERROR -> R.string.kt_temporary_error
    SourceHealth.NO_DATA -> R.string.kt_no_data
})
