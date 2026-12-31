// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dev.fuyu.app.R
import dev.fuyu.app.manga.FuyuShortcuts
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText

@Composable
internal fun ShortcutSettings(onBack: () -> Unit) {
    val context = LocalContext.current
    var recent by remember { mutableStateOf(FuyuShortcuts.showRecent(context)) }
    var hideAdult by remember { mutableStateOf(FuyuShortcuts.hideAdult(context)) }
    SettingsScaffold(uiText(R.string.shortcuts_title), onBack) {
        SettingsToggle(Icons.Default.History, uiText(R.string.shortcut_recent), null, recent) {
            recent = it; FuyuShortcuts.configure(context, recent, hideAdult)
        }
        SettingsToggle(Icons.Default.Warning, uiText(R.string.shortcut_hide_adult), uiText(R.string.shortcut_unknown_hint), hideAdult) {
            hideAdult = it; FuyuShortcuts.configure(context, recent, hideAdult)
        }
    }
}
