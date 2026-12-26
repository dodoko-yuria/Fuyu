package dev.sakura.app.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.uiText

enum class BatchDownloadMode { Unread, All, Missing, Custom }

@Composable
internal fun LibraryDeleteDialog(hasLocal: Boolean, onDismiss: () -> Unit, onConfirm: (Boolean, Boolean) -> Unit) {
    var fromLibrary by rememberSaveable { mutableStateOf(true) }
    var downloads by rememberSaveable { mutableStateOf(false) }
    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.ui_213)) },
        text = {
            Column {
                DeleteOption(uiText(R.string.library_delete_novels), fromLibrary) { fromLibrary = it }
                DeleteOption(uiText(R.string.library_delete_downloads), downloads) { downloads = it }
                if (hasLocal && fromLibrary) {
                    Spacer(Modifier.height(8.dp))
                    Text(uiText(R.string.local_delete_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = fromLibrary || downloads, onClick = { onConfirm(fromLibrary, downloads) }) {
                Text(uiText(R.string.library_action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}

@Composable
private fun DeleteOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    dev.sakura.app.ui.SakuraCheckRow(label, checked, onChange = onChange)
}

@Composable
internal fun BatchDownloadDialog(onDismiss: () -> Unit, onConfirm: (BatchDownloadMode, Int?) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(BatchDownloadMode.Unread) }
    var count by rememberSaveable { mutableStateOf("20") }
    val amount = count.toIntOrNull()?.takeIf { it > 0 }
    SakuraAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.library_download_title)) },
        text = {
            Column(Modifier.selectableGroup().then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))) {
                for ((option, label) in listOf(
                    BatchDownloadMode.Unread to R.string.library_download_unread,
                    BatchDownloadMode.All to R.string.ui_220,
                    BatchDownloadMode.Missing to R.string.library_download_missing,
                    BatchDownloadMode.Custom to R.string.library_download_custom,
                )) {
                    dev.sakura.app.ui.settings.SettingsRadioRow(uiText(label), selected = mode == option) { mode = option }
                }
                if (mode == BatchDownloadMode.Custom) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = count,
                        onValueChange = { if (it.length <= 9 && it.all(Char::isDigit)) count = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(uiText(R.string.library_download_count)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = amount == null,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = mode != BatchDownloadMode.Custom || amount != null,
                onClick = { onConfirm(mode, amount) }) { Text(uiText(R.string.library_action_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}
