// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.manga.copyLimited
import dev.fuyu.app.network.SourceDns
import dev.fuyu.app.network.SourceNetwork
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Network options used by the built-in manga sources. Changes apply to subsequent requests. */
@Composable
internal fun FuyuNetworkSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { SourceNetwork(context).prefs }
    val scope = rememberCoroutineScope()
    var dns by remember { mutableStateOf(SourceDns.read(prefs)) }
    var proxy by remember { mutableStateOf(prefs.getString("proxyHost", "").orEmpty()) }
    var port by remember { mutableStateOf(prefs.getInt("proxyPort", 8080)) }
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                certificateError = true
            }
        }
    }

    ListItem(headlineContent = { Text(uiText(R.string.network_clear_cookies)) },
        modifier = Modifier.clickable { dialog = "cookies" })
    if (dialog == "cookies") AlertDialog(onDismissRequest = { dialog = "" },
        title = { Text(uiText(R.string.network_clear_cookies)) },
        text = { Text(uiText(R.string.network_cookies_hint)) },
        confirmButton = { TextButton(onClick = {
            runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
            dialog = ""
        }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })

    ListItem(
        headlineContent = { Text(uiText(R.string.network_dns)) },
        supportingContent = { Text(dnsLabel(dns)) },
        modifier = Modifier.clickable { dialog = "dns" },
    )
    ListItem(
        headlineContent = { Text(uiText(R.string.network_proxy)) },
        supportingContent = { Text(if (proxy.isBlank()) uiText(R.string.network_off) else "$proxy:$port") },
        modifier = Modifier.clickable { dialog = "proxy" },
    )
    ListItem(
        headlineContent = { Text(uiText(R.string.network_certificate)) },
        supportingContent = {
            Text(uiText(if (certificateError) R.string.network_cert_error else R.string.network_cert_hint))
        },
        trailingContent = {
            Switch(checked = hasCertificate, onCheckedChange = { enabled ->
                if (enabled) certificatePicker.launch(arrayOf("*/*"))
                else {
                    prefs.edit().remove("sourceCertificate").apply()
                    hasCertificate = false
                    certificateError = false
                }
            })
        },
    )

    if (dialog == "dns") AlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(uiText(R.string.network_dns)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SourceDns.entries.forEach { option ->
                    ListItem(
                        headlineContent = { Text(dnsLabel(option)) },
                        leadingContent = { RadioButton(selected = option == dns, onClick = null) },
                        modifier = Modifier.clickable {
                            dns = option
                            SourceDns.write(prefs, option)
                            dialog = ""
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.network_cancel)) } },
    )

    if (dialog == "proxy") {
        var hostInput by remember { mutableStateOf(proxy) }
        var portInput by remember { mutableStateOf(port.toString()) }
        val host = hostInput.trim()
        val number = portInput.toIntOrNull()
        val valid = host.isEmpty() || (host.matches(Regex("[A-Za-z0-9.:-]+")) && number != null && number in 1..65535)
        AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text(uiText(R.string.network_proxy)) },
            text = {
                Column {
                    OutlinedTextField(hostInput, { hostInput = it }, singleLine = true,
                        label = { Text(uiText(R.string.network_host)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(portInput, { portInput = it }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(uiText(R.string.network_port)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    proxy = host
                    port = number?.takeIf { it in 1..65535 } ?: 8080
                    prefs.edit().putString("proxyHost", proxy).putInt("proxyPort", port).apply()
                    dialog = ""
                }) { Text(uiText(R.string.network_save)) }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.network_cancel)) } },
        )
    }
}

private fun dnsLabel(provider: SourceDns): String = when (provider) {
    SourceDns.SYSTEM -> uiText(R.string.network_system)
    SourceDns.ADGUARD_UNFILTERED -> uiText(R.string.network_dns_unfiltered)
    else -> provider.title
}
