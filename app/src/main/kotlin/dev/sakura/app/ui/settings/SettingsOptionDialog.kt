package dev.sakura.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import dev.sakura.app.ui.sakuraModalWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.ui.SakuraDialog

@Composable
internal fun SettingsOptionDialog(title: String, onDismiss: () -> Unit, onConfirm: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val dialogWidth = sakuraModalWidth()

    SakuraDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.width(dialogWidth),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            contentColor = AlertDialogDefaults.textContentColor,
        ) {
            Column(
                Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = AlertDialogDefaults.titleContentColor)
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 16.dp),
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium, content = content)
                }
                androidx.compose.foundation.layout.Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = onDismiss) {
                        Text(uiText(if (onConfirm == null) R.string.ui_162 else R.string.ui_103))
                    }
                    if (onConfirm != null) TextButton(onClick = onConfirm) { Text(uiText(R.string.library_action_ok)) }
                }
            }
        }
    }
}

/** One radio row style shared by settings and sorting dialogs. */
@Composable
internal fun SettingsRadioRow(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ),
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    )
}

@Composable
internal fun SettingsRadioDialog(
    title: String,
    choices: List<String>,
    selected: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    confirmSelection: Boolean = false,
) {
    var draft by androidx.compose.runtime.saveable.rememberSaveable(selected) { androidx.compose.runtime.mutableIntStateOf(selected) }
    SettingsOptionDialog(title, onDismiss, onConfirm = if (confirmSelection) ({ onSelect(draft); onDismiss() }) else null) {
        Column(Modifier.selectableGroup()) {
            choices.forEachIndexed { index, label ->
                SettingsRadioRow(label, index == if (confirmSelection) draft else selected) {
                    if (confirmSelection) draft = index else { onSelect(index); onDismiss() }
                }
            }
        }
    }
}
