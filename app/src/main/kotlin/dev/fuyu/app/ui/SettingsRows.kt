// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.fuyu.app.R
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.uiText

@Composable
internal fun SettingsToggle(icon: ImageVector, title: String, hint: String?, checked: Boolean,
    enabled: Boolean = true, change: (Boolean) -> Unit) {
    val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    ListItem(
        headlineContent = { Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else inactive) },
        supportingContent = if (hint == null) null else { { Text(hint, color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else inactive) } },
        leadingContent = { SettingsIcon(icon, enabled) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.settingsAnchor(title).fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
    )
}

@Composable
internal fun ChoiceSetDialog(title: String, options: List<Pair<String, String>>, selected: Set<String>,
    dismiss: () -> Unit, save: (Set<String>) -> Unit) {
    var draft by remember(title) { mutableStateOf(selected) }
    dev.fuyu.app.ui.settings.SettingsOptionDialog(title, dismiss, onConfirm = { save(draft); dismiss() }) {
        options.forEach { (id, name) ->
            ListItem(headlineContent = { Text(name) },
                leadingContent = { Checkbox(checked = id in draft, onCheckedChange = null) },
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                modifier = Modifier.fillMaxWidth().selectable(id in draft, role = Role.Checkbox) {
                    draft = if (id in draft) draft - id else draft + id
                })
        }
    }
}
