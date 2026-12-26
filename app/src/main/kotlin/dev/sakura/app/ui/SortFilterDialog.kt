package dev.sakura.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.ui.settings.SettingsRadioRow
import dev.sakura.app.uiText

/** Shared radio-row layout with explicit apply/cancel for all collection filters. */
@Composable
internal fun SortFilterDialog(onDismiss: () -> Unit, onConfirm: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    SakuraAlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.sort_filters)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), content = content) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } })
}

@Composable
internal fun SortFilterRows(labels: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.selectableGroup()) {
        labels.forEachIndexed { index, label -> SettingsRadioRow(uiText(label), selected == index) { onSelect(index) } }
    }
}

@Composable
internal fun TriStateFilter(yes: Int, no: Int, selected: Int, onSelect: (Int) -> Unit) {
    Spacer(Modifier.height(8.dp))
    Text(uiText(yes), style = MaterialTheme.typography.labelLarge)
    SortFilterRows(listOf(R.string.filter_all, yes, no), selected, onSelect)
}
