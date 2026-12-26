package dev.sakura.app.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TouchApp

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
import dev.sakura.app.R
import dev.sakura.app.data.ReaderPrefs
import dev.sakura.app.uiText

@Composable
internal fun TapLayoutSection(prefs: ReaderPrefs) {
    val custom by prefs.customTapZones.collectAsStateWithLifecycle()
    val layout by prefs.tapLayout.collectAsStateWithLifecycle()
    val labels = listOf(R.string.tap_menu, R.string.tap_back, R.string.tap_forward, R.string.tap_prev_chapter, R.string.tap_next_chapter, R.string.tap_none)
    var selected by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.fillMaxWidth().clickable { prefs.setCustomTapZones(!custom) }, verticalAlignment = Alignment.CenterVertically) {
        SettingsLabel(Icons.Default.TouchApp, modifier = Modifier.weight(1f)) { Text(uiText(R.string.tap_custom), modifier = Modifier.weight(1f)) }
        Switch(custom, prefs::setCustomTapZones)
    }
    if (custom) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(uiText(R.string.tap_layout), style = MaterialTheme.typography.titleMedium)
                for (row in 0..2) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (col in 0..2) {
                            val index = row * 3 + col
                            Surface(shape = RoundedCornerShape(10.dp), color = if (layout[index] == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.weight(1f).aspectRatio(0.92f).clickable { selected = index }) {
                                Box(Modifier.padding(5.dp), contentAlignment = Alignment.Center) {
                                    Text(uiText(labels[layout[index]]), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = prefs::resetTapLayout) { Text(uiText(R.string.tap_reset)) }
            }
        }
    }
    selected?.let { index ->
        SettingsOptionDialog(uiText(R.string.tap_layout), onDismiss = { selected = null }) {
            Column {
                labels.forEachIndexed { action, label ->
                    val allowed = action == 0 || layout[index] != 0 || layout.count { it == 0 } > 1
                    SettingsRadioRow(uiText(label), selected = layout[index] == action, enabled = allowed) {
                        prefs.setTapAction(index, action)
                        selected = null
                    }
                }
                Text(uiText(R.string.tap_keep_menu), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
