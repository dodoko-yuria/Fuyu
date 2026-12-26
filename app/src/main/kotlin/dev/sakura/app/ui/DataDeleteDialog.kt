package dev.sakura.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.uiText

@Composable
internal fun DataDeleteDialog(
    title: String, originals: Int, translations: Int,
    originalSize: String? = null, translationSize: String? = null, sharedSize: String? = null,
    description: String? = null,
    enabled: Boolean = true, selectOriginals: Boolean = true,
    onDismiss: () -> Unit, onConfirm: (Boolean, Boolean) -> Unit,
) {
    var original by rememberSaveable(originals > 0, selectOriginals) { mutableStateOf(selectOriginals && originals > 0) }
    var translated by rememberSaveable { mutableStateOf(false) }
    SakuraAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (description != null) Text(description, Modifier.padding(bottom = 8.dp))
            SakuraCheckRow(uiText(R.string.delete_downloaded_count, originals), original && originals > 0,
                enabled = enabled && originals > 0, supporting = originalSize) { original = it }
            SakuraCheckRow(uiText(R.string.delete_translated_count, translations), translated && translations > 0,
                enabled = enabled && translations > 0, supporting = translationSize) { translated = it }
            if (sharedSize != null) Text(uiText(R.string.storage_shared_delete_bytes, sharedSize),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(uiText(R.string.data_delete_warning), Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = {
        TextButton(enabled = enabled && (original && originals > 0 || translated && translations > 0), onClick = {
            onConfirm(original && originals > 0, translated && translations > 0)
        }) { Text(uiText(R.string.library_action_ok)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.ui_103)) } })
}
