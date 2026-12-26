package dev.sakura.app.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.foundation.layout.height

import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import dev.sakura.plugin.SourceDns
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.ReaderPrefs
import org.koin.compose.koinInject
import dev.sakura.app.ui.SakuraAlertDialog

@Composable
internal fun MobileDownloadPrompt() {
    val downloads: ChapterDownloads = koinInject()
    val pending by downloads.approval.collectAsStateWithLifecycle()
    pending?.let { answer ->
        SakuraAlertDialog(onDismissRequest = { answer.complete(false) }, title = { Text(uiText(R.string.network_mobile)) },
            text = { Text(uiText(R.string.network_confirm)) },
            confirmButton = { TextButton(onClick = { answer.complete(true) }) { Text(uiText(R.string.network_allow)) } },
            dismissButton = { TextButton(onClick = { answer.complete(false) }) { Text(uiText(R.string.ui_103)) } })
    }
}

@Composable
internal fun NetworkPage(onBack: () -> Unit) {
    val downloads: ChapterDownloads = koinInject()
    val reader: ReaderPrefs = koinInject()
    val prefs = downloads.network
    val preload by reader.preloadNext.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(downloads.mobileMode) }
    var preloadRestricted by remember { mutableStateOf(prefs.getBoolean("preloadUnmetered", false)) }
    var proxy by remember { mutableStateOf(prefs.getString("proxyHost", "").orEmpty()) }
    var editingProxy by remember { mutableStateOf(false) }
    var dns by remember { mutableStateOf(SourceDns.read(prefs)) }
    SettingsScaffold(uiText(R.string.network_title), onBack) {
        SectionTitle(uiText(R.string.network_mobile_section))
        NetworkChoice(Icons.Default.Download, R.string.network_mobile, listOf(R.string.network_ask, R.string.network_always, R.string.queue_wifi_only).map { uiText(it) },
            listOf("ask", "always", "wifi").indexOf(mode).coerceAtLeast(0)) { index ->
            mode = listOf("ask", "always", "wifi")[index]
            downloads.setMobileMode(mode)
        }
        NetworkChoice(Icons.Default.Cached, R.string.reader_prefetch, listOf(R.string.network_off, R.string.network_always, R.string.network_unmetered).map { uiText(it) },
            if (!preload) 0 else if (preloadRestricted) 2 else 1) {
            preloadRestricted = it == 2
            prefs.edit().putBoolean("preloadUnmetered", preloadRestricted).apply()
            reader.setPreloadNext(it != 0)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        SectionTitle(uiText(R.string.network_connection))
        ListItem(headlineContent = { Text(uiText(R.string.network_proxy)) },
            leadingContent = { SettingsIcon(Icons.Default.Public) },
            supportingContent = { Text(if (proxy.isBlank()) uiText(R.string.network_off) else "$proxy:${prefs.getInt("proxyPort", 8080)}") },
            modifier = Modifier.clickable { editingProxy = true })
        NetworkChoice(Icons.Default.Dns, R.string.network_doh, SourceDns.entries.map { provider ->
            when (provider) {
                SourceDns.SYSTEM -> uiText(R.string.network_dns_system)
                SourceDns.ADGUARD_UNFILTERED -> uiText(R.string.network_dns_unfiltered)
                else -> provider.title
            }
        }, dns.ordinal) { index ->
            dns = SourceDns.entries[index]
            SourceDns.write(prefs, dns)
        }
        Text(uiText(R.string.network_restart), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NetworkToggle(Icons.Default.Image, R.string.network_image_proxy, prefs, "imageProxy", R.string.network_image_hint)
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        SectionTitle(uiText(R.string.network_troubleshoot))
        CertificateSetting(prefs)
        NetworkToggle(Icons.Default.WifiOff, R.string.network_skip, prefs, "skipConnection", R.string.network_skip_hint)
    }
    if (editingProxy) {
        var host by remember { mutableStateOf(proxy) }
        var port by remember { mutableStateOf(prefs.getInt("proxyPort", 8080).toString()) }
        val valid = host.isBlank() || (Regex("[A-Za-z0-9.:-]+").matches(host.trim()) && (port.toIntOrNull() ?: 0) in 1..65535)
        SakuraAlertDialog(onDismissRequest = { editingProxy = false }, title = { Text(uiText(R.string.network_proxy)) },
            text = { Column {
                OutlinedTextField(host, { host = it }, singleLine = true, label = { Text(uiText(R.string.network_host)) })
                OutlinedTextField(port, { port = it }, singleLine = true, label = { Text(uiText(R.string.network_port)) })
            } }, confirmButton = { TextButton(enabled = valid, onClick = {
                proxy = host.trim()
                prefs.edit().putString("proxyHost", proxy).putInt("proxyPort", port.toIntOrNull() ?: 8080).apply()
                editingProxy = false
            }) { Text(uiText(R.string.ui_233)) } },
            dismissButton = { TextButton(onClick = { editingProxy = false }) { Text(uiText(R.string.ui_103)) } })
    }
}

@Composable
private fun NetworkToggle(icon: ImageVector, label: Int, prefs: android.content.SharedPreferences, key: String, hint: Int? = null) {
    var checked by remember(key) { mutableStateOf(prefs.getBoolean(key, false)) }
    ListItem(headlineContent = { Text(uiText(label)) }, leadingContent = { SettingsIcon(icon) }, supportingContent = { if (hint != null) Text(uiText(hint)) },
        trailingContent = { Switch(checked, { checked = it; prefs.edit().putBoolean(key, it).apply() }) })
}

@Composable
private fun NetworkChoice(icon: ImageVector, label: Int, choices: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(uiText(label)) }, leadingContent = { SettingsIcon(icon) }, supportingContent = { Text(choices[selected]) },
        modifier = Modifier.clickable { open = true })
    if (open) SettingsRadioDialog(
        title = uiText(label),
        choices = choices,
        selected = selected,
        onDismiss = { open = false },
        onSelect = onSelect,
    )
}

@Composable
private fun CertificateSetting(prefs: android.content.SharedPreferences) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(prefs.contains("sourceCertificate")) }
    var error by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            try {
                val certificate = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use {
                        java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(it)
                    }
                }
                prefs.edit().putString("sourceCertificate", android.util.Base64.encodeToString(certificate.encoded, android.util.Base64.NO_WRAP)).apply()
                installed = true
                error = false
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (e: Exception) { error = true }
        }
    }
    ListItem(headlineContent = { Text(uiText(R.string.network_certificate)) },
            leadingContent = { SettingsIcon(Icons.Default.VerifiedUser) },
        supportingContent = { Text(uiText(if (error) R.string.network_cert_error else R.string.network_cert_hint)) },
        trailingContent = { Switch(installed, { enable ->
            if (enable) picker.launch(arrayOf("*/*"))
            else { prefs.edit().remove("sourceCertificate").apply(); installed = false }
        }) })
}
