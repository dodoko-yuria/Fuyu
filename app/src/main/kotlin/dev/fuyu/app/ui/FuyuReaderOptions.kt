// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText

internal fun tapLabel(action: ReaderTap): Int = when (action) {
    ReaderTap.MENU -> R.string.reader_tap_menu
    ReaderTap.PREVIOUS -> R.string.reader_tap_previous
    ReaderTap.NEXT -> R.string.reader_tap_next
    ReaderTap.PREVIOUS_CHAPTER -> R.string.reader_tap_previous_chapter
    ReaderTap.NEXT_CHAPTER -> R.string.reader_tap_next_chapter
    ReaderTap.NONE -> R.string.reader_tap_none
}

@Composable
internal fun ReaderSwitch(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(uiText(label)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.clickable { change(!checked) })
}

@Composable
internal fun ReaderOptionsSection(vm: MangaViewModel) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    var zone by remember { mutableStateOf<Int?>(null) }
    var brightness by remember { mutableStateOf(false) }
    ReaderSwitch(R.string.reader_volume_keys, prefs.volume) { vm.setReaderPreferences(prefs.copy(volume = it)) }
    ReaderSwitch(R.string.reader_keep_awake, prefs.awake) { vm.setReaderPreferences(prefs.copy(awake = it)) }
    ReaderSwitch(R.string.reader_lock_orientation, prefs.lockOrientation) { vm.setReaderPreferences(prefs.copy(lockOrientation = it)) }
    ReaderSwitch(R.string.reader_custom_brightness, prefs.brightness >= 0f) {
        vm.setReaderPreferences(prefs.copy(brightness = if (it) .5f else -1f))
    }
    if (prefs.brightness >= 0f) {
        Text(uiText(R.string.reader_brightness, (prefs.brightness * 100).toInt()), Modifier.padding(horizontal = 16.dp))
        Slider(prefs.brightness.coerceIn(.01f, 1f), { vm.setReaderPreferences(prefs.copy(brightness = it)) },
            valueRange = .01f..1f, modifier = Modifier.padding(horizontal = 16.dp))
    }
    ReaderSwitch(R.string.reader_custom_zones, prefs.customZones) { vm.setReaderPreferences(prefs.copy(customZones = it)) }
    if (prefs.customZones) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in 0..2) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (col in 0..2) {
                    val i = row * 3 + col
                    Box(Modifier.weight(1f).height(64.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .clickable { zone = i }.padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(uiText(tapLabel(prefs.zones[i])), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            TextButton(onClick = { vm.setReaderPreferences(prefs.copy(zones = defaultTapZones())) }) { Text(uiText(R.string.settings_reset)) }
        }
    }
    if (zone != null) {
        val i = zone!!
        FuyuAlertDialog(onDismissRequest = { zone = null }, title = { Text(uiText(R.string.reader_custom_zones)) }, text = {
            Column {
                ReaderTap.entries.forEach { action -> SettingsRadioRow(uiText(tapLabel(action)), prefs.zones[i] == action) {
                    val zones = prefs.zones.toMutableList().apply { set(i, action) }
                    vm.setReaderPreferences(prefs.copy(zones = zones)); zone = null
                } }
            }
        }, confirmButton = { TextButton(onClick = { zone = null }) { Text(uiText(R.string.action_close)) } })
    }
    TextButton(onClick = { brightness = !brightness }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(uiText(if (brightness) R.string.reader_hide_network else R.string.reader_network))
    }
    if (brightness) NetworkPolicySettings(vm)
}

@Composable
internal fun NetworkPolicySettings(vm: MangaViewModel) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    var policy by remember { mutableStateOf("") }
    val policies = listOf(R.string.network_policy_ask, R.string.network_policy_always, R.string.network_policy_unmetered, R.string.network_policy_never)
    ListItem(headlineContent = { Text(uiText(R.string.download_network_policy)) },
        supportingContent = { Text(uiText(policies[prefs.downloads.ordinal])) }, modifier = Modifier.clickable { policy = "downloads" })
    ListItem(headlineContent = { Text(uiText(R.string.preload_network_policy)) },
        supportingContent = { Text(uiText(policies[prefs.preload.ordinal])) }, modifier = Modifier.clickable { policy = "preload" })
    if (policy.isNotEmpty()) {
        val current = if (policy == "downloads") prefs.downloads else prefs.preload
        FuyuAlertDialog(onDismissRequest = { policy = "" }, title = { Text(uiText(if (policy == "downloads") R.string.download_network_policy else R.string.preload_network_policy)) },
            text = { Column {
                NetworkPolicy.entries.forEach { option ->
                    if (policy != "downloads" || option != NetworkPolicy.NEVER) SettingsRadioRow(uiText(policies[option.ordinal]), current == option) {
                        vm.setReaderPreferences(if (policy == "downloads") prefs.copy(downloads = option) else prefs.copy(preload = option))
                        policy = ""
                    }
                }
            } }, confirmButton = { TextButton(onClick = { policy = "" }) { Text(uiText(R.string.action_close)) } })
    }
}
