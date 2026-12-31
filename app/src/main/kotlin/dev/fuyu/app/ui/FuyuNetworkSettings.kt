// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.copyLimited
import dev.fuyu.app.network.SourceDns
import dev.fuyu.app.network.SourceNetwork
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.ui.settings.SettingsRadioDialog
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Network settings use the same list rows and choice dialogs as the other settings pages. */
@Composable
internal fun FuyuNetworkSettings(vm: MangaViewModel, onCookiesCleared: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { SourceNetwork(context).prefs }
    val scope = rememberCoroutineScope()
    var dns by remember { mutableStateOf(SourceDns.read(prefs)) }
    var proxy by remember { mutableStateOf(prefs.getString("proxyHost", "").orEmpty()) }
    var port by remember { mutableIntStateOf(prefs.getInt("proxyPort", 8080)) }
    var hasCertificate by remember { mutableStateOf(prefs.contains("sourceCertificate")) }
    var certificateError by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }

    val certificatePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val encoded = withContext(Dispatchers.IO) {
                    val bytes = ByteArrayOutputStream()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        copyLimited(input, bytes, 1024L * 1024) { true }
                    }
                    val certificate = SourceNetwork.decodeCertificate(bytes.toByteArray())
                    Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)
                }
                prefs.edit().putString("sourceCertificate", encoded).apply()
                hasCertificate = true
                certificateError = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { certificateError = true }
        }
    }

    NetworkPolicySettings(vm)
    Spacer(Modifier.height(8.dp))
    SectionTitle(uiText(R.string.fuyu_network_connection))
    NetworkSettingRow(Icons.Default.Public, R.string.network_proxy,
        if (proxy.isBlank()) uiText(R.string.network_off) else "$proxy:$port") { dialog = "proxy" }
    NetworkSettingRow(Icons.Default.Dns, R.string.network_dns, dnsLabel(dns)) { dialog = "dns" }
    Text(uiText(R.string.port_network_restart), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    SectionTitle(uiText(R.string.fuyu_network_troubleshoot))
    SettingsToggle(Icons.Default.VerifiedUser, uiText(R.string.network_certificate),
        uiText(if (certificateError) R.string.network_cert_error else R.string.network_cert_hint), hasCertificate) { enabled ->
        if (enabled) certificatePicker.launch(arrayOf("*/*"))
        else dialog = "certificate_reset"
    }
    NetworkSettingRow(Icons.Default.Cookie, R.string.network_clear_cookies, null) { dialog = "cookies" }

    if (dialog == "certificate_reset") FuyuAlertDialog(onDismissRequest = { dialog = "" },
        title = { Text(uiText(R.string.network_certificate)) },
        text = { Text(uiText(R.string.settings_reset)) },
        confirmButton = { TextButton(onClick = {
            prefs.edit().remove("sourceCertificate").apply()
            hasCertificate = false
            certificateError = false
            dialog = ""
        }) { Text(uiText(R.string.settings_reset)) } },
        dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })

    if (dialog == "cookies") FuyuAlertDialog(onDismissRequest = { dialog = "" },
        title = { Text(uiText(R.string.network_clear_cookies)) },
        text = { Text(uiText(R.string.network_cookies_hint)) },
        confirmButton = { TextButton(onClick = {
            runCatching { android.webkit.CookieManager.getInstance().removeAllCookies { onCookiesCleared() } }
                .onFailure { onCookiesCleared() }
            dialog = ""
        }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })

    if (dialog == "dns") SettingsRadioDialog(uiText(R.string.network_dns),
        SourceDns.entries.map(::dnsLabel), SourceDns.entries.indexOf(dns), onDismiss = { dialog = "" },
        onSelect = { index -> dns = SourceDns.entries[index]; SourceDns.write(prefs, dns) })

    if (dialog == "proxy") {
        var hostInput by remember { mutableStateOf(proxy) }
        var portInput by remember { mutableStateOf(port.toString()) }
        val host = hostInput.trim()
        val number = portInput.toIntOrNull()
        val valid = host.isEmpty() || (host.matches(Regex("[A-Za-z0-9.:-]+")) && number != null && number in 1..65535)
        FuyuAlertDialog(onDismissRequest = { dialog = "" },
            title = { Text(uiText(R.string.network_proxy)) },
            text = { Column {
                OutlinedTextField(hostInput, { hostInput = it }, singleLine = true,
                    label = { Text(uiText(R.string.network_host)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(portInput, { portInput = it }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(uiText(R.string.network_port)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            } },
            confirmButton = { TextButton(enabled = valid, onClick = {
                proxy = host
                port = number?.takeIf { it in 1..65535 } ?: 8080
                prefs.edit().putString("proxyHost", proxy).putInt("proxyPort", port).apply()
                dialog = ""
            }) { Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.network_cancel)) } })
    }
}

@Composable
private fun NetworkSettingRow(icon: ImageVector, label: Int, summary: String?, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(uiText(label)) },
        leadingContent = { SettingsIcon(icon) },
        supportingContent = if (summary == null) null else { { Text(summary) } },
        modifier = Modifier.settingsAnchor(label).clickable(onClick = onClick))
}

private fun dnsLabel(provider: SourceDns): String = when (provider) {
    SourceDns.SYSTEM -> uiText(R.string.network_system)
    SourceDns.ADGUARD_UNFILTERED -> uiText(R.string.network_dns_unfiltered)
    else -> provider.title
}
