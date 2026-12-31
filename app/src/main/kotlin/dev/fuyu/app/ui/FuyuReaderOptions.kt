// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.ui.settings.SettingsLabel
import dev.fuyu.app.ui.settings.SettingsOptionDialog
import androidx.compose.ui.graphics.vector.ImageVector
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
    val icon: ImageVector = when (label) {
        R.string.reader_volume_keys -> Icons.Default.VolumeUp
        R.string.reader_keep_awake -> Icons.Default.Visibility
        R.string.reader_lock_orientation -> Icons.Default.ScreenRotation
        R.string.manga_trim -> Icons.Default.Crop
        R.string.reader_custom_brightness -> Icons.Default.Brightness6
        R.string.reader_custom_zones -> Icons.Default.TouchApp
        R.string.update_wifi, R.string.update_unmetered -> Icons.Default.Wifi
        R.string.update_charging -> Icons.Default.BatteryChargingFull
        R.string.update_notifications -> Icons.Default.Notifications
        R.string.update_skip_read, R.string.update_metadata -> Icons.Default.Sync
        else -> Icons.Default.MenuBook
    }
    ListItem(headlineContent = { Text(uiText(label)) },
        leadingContent = { SettingsIcon(icon) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.settingsAnchor(if (label == R.string.reader_volume_keys && !checked &&
            dev.fuyu.app.ui.LocalSettingsTarget.current == R.string.fuyu_invert_volume) R.string.fuyu_invert_volume else label)
            .clickable { change(!checked) })
}

@Composable
internal fun ReaderOptionsSection(vm: MangaViewModel, onHidden: () -> Unit) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    var zone by remember { mutableStateOf<Int?>(null) }
    ReaderSwitch(R.string.reader_volume_keys, prefs.volume) { vm.setReaderPreferences(prefs.copy(volume = it)) }
    if (prefs.volume) ReaderSwitch(R.string.fuyu_invert_volume, prefs.volumeInverted) {
        vm.setReaderPreferences(prefs.copy(volumeInverted = it))
    }
    ReaderSwitch(R.string.reader_keep_awake, prefs.awake) { vm.setReaderPreferences(prefs.copy(awake = it)) }
    var orientationDialog by remember { mutableStateOf(false) }
    val orientationLabels = listOf(R.string.reader_orientation_system, R.string.reader_orientation_portrait,
        R.string.reader_orientation_landscape, R.string.reader_orientation_lock)
    ListItem(headlineContent = { Text(uiText(R.string.reader_lock_orientation)) },
        supportingContent = { Text(uiText(orientationLabels[prefs.orientation.ordinal])) },
        leadingContent = { SettingsIcon(Icons.Default.ScreenRotation) }, modifier = Modifier.settingsAnchor(R.string.reader_lock_orientation).clickable { orientationDialog = true })
    if (orientationDialog) FuyuAlertDialog(onDismissRequest = { orientationDialog = false },
        title = { Text(uiText(R.string.reader_lock_orientation)) }, text = { Column {
            ReaderOrientation.entries.forEach { option ->
                SettingsRadioRow(uiText(orientationLabels[option.ordinal]), prefs.orientation == option) {
                    vm.setReaderPreferences(prefs.copy(orientation = option, lockOrientation = option == ReaderOrientation.LOCK_CURRENT))
                    orientationDialog = false
                }
            }
        } }, confirmButton = { TextButton(onClick = { orientationDialog = false }) { Text(uiText(R.string.action_close)) } })
    ReaderSwitch(R.string.reader_erase_gesture, prefs.eraseGesture) { vm.setReaderPreferences(prefs.copy(eraseGesture = it)) }
    ListItem(headlineContent = { Text(uiText(R.string.reader_hidden_images)) },
        leadingContent = { SettingsIcon(Icons.Default.VisibilityOff) },
        modifier = Modifier.settingsAnchor(R.string.reader_hidden_images).clickable(onClick = onHidden))
    var tutorial by remember { mutableStateOf(false) }
    TextButton(onClick = { tutorial = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(uiText(R.string.reader_erase_tutorial))
    }
    if (tutorial) dev.fuyu.app.manga.EraseTutorial { tutorial = false }
    ReaderSwitch(R.string.reader_adaptive_pace, prefs.adaptivePace) { vm.setReaderPreferences(prefs.copy(adaptivePace = it)) }
    if (prefs.adaptivePace) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val status = remember(context) { dev.fuyu.app.reader.pace.ReaderPaceTracker(context).state.value }
        for ((name, reading) in listOf("Webtoon" to status.webtoon, uiText(R.string.fuyu_reader_mode) to status.paged)) {
            Text(name + " · " + if (reading.isReady) uiText(R.string.reader_pace_ready)
                else uiText(R.string.reader_pace_learning, reading.have, reading.need),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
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
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in 0..2) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (col in 0..2) {
                    val i = row * 3 + col
                    Box(Modifier.weight(1f).aspectRatio(.92f).background(
                        if (prefs.zones[i] == ReaderTap.MENU) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(10.dp))
                        .clickable { zone = i }.padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(uiText(tapLabel(prefs.zones[i])), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            TextButton(onClick = { vm.setReaderPreferences(prefs.copy(zones = defaultTapZones())) }) { Text(uiText(R.string.settings_reset)) }
        }
        }
    }
    if (zone != null) {
        val i = zone!!
        SettingsOptionDialog(title = uiText(R.string.reader_custom_zones), onDismiss = { zone = null }) {
            Column {
                ReaderTap.entries.forEach { action ->
                    val allowed = action == ReaderTap.MENU || prefs.zones[i] != ReaderTap.MENU || prefs.zones.count { it == ReaderTap.MENU } > 1
                    SettingsRadioRow(uiText(tapLabel(action)), prefs.zones[i] == action, enabled = allowed) {
                    val zones = prefs.zones.toMutableList().apply { set(i, action) }
                    vm.setReaderPreferences(prefs.copy(zones = zones)); zone = null
                    }
                }
            }
        }
    }
}

@Composable
internal fun NetworkPolicySettings(vm: MangaViewModel) {
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    var policy by remember { mutableStateOf("") }
    val policies = listOf(R.string.network_policy_ask, R.string.network_policy_always, R.string.network_policy_unmetered, R.string.network_policy_never)
    SectionTitle(uiText(R.string.port_mobile_data))
    ListItem(headlineContent = { Text(uiText(R.string.download_network_policy)) },
        leadingContent = { SettingsIcon(Icons.Default.Download) }, supportingContent = { Text(uiText(policies[prefs.downloads.ordinal])) }, modifier = Modifier.clickable { policy = "downloads" })
    ListItem(headlineContent = { Text(uiText(R.string.port_preload_hint)) },
        leadingContent = { SettingsIcon(Icons.Default.Cached) }, supportingContent = { Text(uiText(policies[prefs.preload.ordinal])) }, modifier = Modifier.clickable { policy = "preload" })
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
