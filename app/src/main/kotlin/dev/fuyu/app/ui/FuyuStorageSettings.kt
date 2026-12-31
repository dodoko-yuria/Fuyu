// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.DownloadFormat
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.ui.settings.SettingsIcon
import dev.fuyu.app.ui.settings.StorageUsageSummary
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun folderLabel(tree: String?): String? {
    val context = LocalContext.current
    val label by produceState<String?>(null, tree) {
        value = withContext(Dispatchers.IO) {
            tree?.let { runCatching {
                val uri = Uri.parse(it)
                val id = DocumentsContract.getTreeDocumentId(uri)
                if (uri.authority == "com.android.externalstorage.documents") {
                    val volume = id.substringBefore(':')
                    val path = id.substringAfter(':', "")
                    val root = if (volume == "primary") android.os.Environment.getExternalStorageDirectory().path else "/storage/$volume"
                    if (path.isEmpty()) root else "$root/$path"
                } else {
                    val document = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                    context.contentResolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: uri.authority
                }
            }.getOrNull() }
        }
    }
    return label
}

/** Reconnection affordance adapted from Sakura 0.32.4 DownloadsPage; storage operations stay in Fuyu. */
@Composable
internal fun StorageSettings(vm: MangaViewModel, onDelete: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val moving by vm.movingDownloads.collectAsStateWithLifecycle()
    val format by vm.downloadFormat.collectAsStateWithLifecycle()
    var formatDialog by remember { mutableStateOf(false) }
    var tree by remember { mutableStateOf(vm.downloadStorage()) }
    var choose by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf<Uri?>(null) }
    var pending by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var reconnectRequired by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val cache by produceState<dev.fuyu.app.manga.MangaRepository.CacheUsage?>(null, downloads) { value = vm.cacheUsage() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { destination = uri; pending = true }
    }
    fun setFolder(uri: Uri?, move: Boolean) {
        val reconnect = uri != null && uri.toString() == tree
        pending = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { vm.setDownloadStorage(uri) }
                tree = vm.downloadStorage()
                result = null
                reconnectRequired = false
                if (move && !reconnect) vm.moveDownloads()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (reconnect) reconnectRequired = true
                Toast.makeText(context, uiText(if (reconnect) R.string.storage_access_error else R.string.fuyu_operation_failed),
                    Toast.LENGTH_LONG).show()
            }
        }
    }
    PageExportSettings()
    val reader by vm.readerPreferences.collectAsStateWithLifecycle()
    ReaderSwitch(R.string.fuyu_auto_cleanup, reader.autoCleanup) { vm.setReaderPreferences(reader.copy(autoCleanup = it)) }
    if (reader.autoCleanup) {
        var keepDialog by remember { mutableStateOf(false) }
        ListItem(headlineContent = { Text(uiText(R.string.fuyu_cleanup_keep, reader.cleanupKeep)) },
            modifier = Modifier.clickable { keepDialog = true })
        if (keepDialog) {
            var value by remember { mutableStateOf(reader.cleanupKeep.toString()) }
            val count = value.toIntOrNull()?.takeIf { it in 0..1000 }
            FuyuAlertDialog(onDismissRequest = { keepDialog = false }, title = { Text(uiText(R.string.fuyu_cleanup_keep_title)) },
                text = { OutlinedTextField(value, { if (it.length <= 4 && it.all(Char::isDigit)) value = it },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)) },
                confirmButton = { TextButton(enabled = count != null, onClick = {
                    vm.setReaderPreferences(reader.copy(cleanupKeep = requireNotNull(count))); keepDialog = false
                }) { Text(uiText(R.string.network_save)) } },
                dismissButton = { TextButton(onClick = { keepDialog = false }) { Text(uiText(R.string.action_cancel)) } })
        }
    }
    SectionTitle(uiText(R.string.fuyu_downloads))
    ListItem(headlineContent = { Text(uiText(R.string.port_storage_folder)) },
        leadingContent = { SettingsIcon(Icons.Default.Folder) },
        supportingContent = { Text(folderLabel(tree) ?: if (tree == null) uiText(R.string.storage_internal) else uiText(R.string.reading_storage_unknown)) },
        modifier = Modifier.settingsAnchor(R.string.port_storage_folder).clickable(enabled = !moving && tasks.isEmpty()) { choose = true })
    ListItem(headlineContent = { Text(uiText(R.string.kt_download_format)) },
        supportingContent = { Text(uiText(if (format == DownloadFormat.CBZ) R.string.kt_format_cbz else R.string.kt_format_folder)) },
        leadingContent = { SettingsIcon(Icons.Default.Inventory2) }, modifier = Modifier.settingsAnchor(R.string.kt_download_format).clickable { formatDialog = true })
    if (formatDialog) FuyuAlertDialog(onDismissRequest = { formatDialog = false },
        title = { Text(uiText(R.string.kt_download_format)) },
        text = { Column {
            DownloadFormat.entries.forEach { option ->
                SettingsRadioRow(uiText(if (option == DownloadFormat.CBZ) R.string.kt_format_cbz else R.string.kt_format_folder),
                    option == format) { vm.setDownloadFormat(option); formatDialog = false }
            }
        } }, confirmButton = { TextButton(onClick = { formatDialog = false }) { Text(uiText(R.string.action_close)) } })
    ListItem(headlineContent = { Text(uiText(R.string.port_verify)) },
        supportingContent = { Text(uiText(R.string.port_verify_hint)) },
        leadingContent = { SettingsIcon(Icons.Default.Build) },
        modifier = Modifier.settingsAnchor(R.string.port_verify).clickable(enabled = !moving && tasks.isEmpty() && !checking) {
            checking = true
            scope.launch {
                try {
                    val verified = vm.verifyDownloads()
                    reconnectRequired = verified.folderUnavailable
                    result = uiText(R.string.port_verify_result, verified.available, verified.unavailable) +
                        if (verified.folderUnavailable) "\n" + uiText(R.string.storage_access_error) else ""
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { result = uiText(R.string.fuyu_operation_failed) }
                finally { checking = false }
            }
        })
    if (checking || moving) LinearProgressIndicator(Modifier.fillMaxWidth())
    result?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall) }
    if (reconnectRequired && tree != null) {
        TextButton(
            onClick = { picker.launch(tree?.let { Uri.parse(it) }) },
            enabled = !moving && tasks.isEmpty(),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) { Text(uiText(R.string.storage_reconnect)) }
    }
    Spacer(Modifier.height(8.dp))
    StorageUsageSummary(downloads, tree, cache)
    ListItem(headlineContent = { Text(uiText(R.string.port_delete_data)) },
        supportingContent = { Text(uiText(R.string.port_delete_hint)) },
        leadingContent = { SettingsIcon(Icons.Default.Delete) }, modifier = Modifier.settingsAnchor(R.string.port_delete_data).clickable(onClick = onDelete))

    if (choose) FuyuAlertDialog(onDismissRequest = { choose = false },
        title = { Text(uiText(R.string.port_storage_folder)) },
        text = { Column {
            TextButton(onClick = { choose = false; destination = null; pending = true }) { Text(uiText(R.string.storage_internal)) }
            TextButton(onClick = { choose = false; picker.launch(null) }) { Text(uiText(R.string.port_choose_folder)) }
        } },
        confirmButton = { TextButton(onClick = { choose = false }) { Text(uiText(R.string.action_cancel)) } })
    if (pending) {
        val reconnect = destination != null && destination.toString() == tree
        FuyuAlertDialog(onDismissRequest = { pending = false },
            title = { Text(uiText(if (reconnect) R.string.storage_reconnect else R.string.port_storage_folder)) },
            text = {
                Text(if (reconnect) uiText(R.string.storage_reconnect_hint) else
                    (folderLabel(destination?.toString()) ?: uiText(if (destination == null) R.string.storage_internal else R.string.reading_storage_unknown)) +
                        if (downloads.isNotEmpty()) "\n\n" + uiText(R.string.storage_move_hint) else "")
            },
            confirmButton = { TextButton(onClick = { setFolder(destination, downloads.isNotEmpty() && !reconnect) }) {
                Text(uiText(if (reconnect) R.string.storage_reconnect else if (downloads.isNotEmpty()) R.string.storage_move else R.string.network_save))
            } },
            dismissButton = { Row {
                if (downloads.isNotEmpty() && !reconnect) {
                    TextButton(onClick = { setFolder(destination, false) }) { Text(uiText(R.string.network_save)) }
                }
                TextButton(onClick = { pending = false }) { Text(uiText(R.string.action_cancel)) }
            } })
    }
}

@Composable
internal fun DeleteDataSettings(vm: MangaViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_clear_cache)) },
        supportingContent = { Text(uiText(R.string.fuyu_cache_hint)) },
        leadingContent = { SettingsIcon(Icons.Default.CleaningServices) },
        modifier = Modifier.settingsAnchor(R.string.fuyu_clear_cache).clickable(enabled = !busy) { confirm = true })
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    DownloadInventory(vm)
    if (confirm) FuyuAlertDialog(onDismissRequest = { confirm = false },
        title = { Text(uiText(R.string.fuyu_clear_cache)) }, text = { Text(uiText(R.string.fuyu_cache_hint)) },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                try { vm.clearCache() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { Toast.makeText(context, uiText(R.string.fuyu_operation_failed), Toast.LENGTH_LONG).show() }
                finally { busy = false }
            }
        }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.action_cancel)) } })
}

@Composable
private fun PageExportSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exports = remember(context) { dev.fuyu.app.manga.ReaderImageExports(context) }
    var tree by remember { mutableStateOf(exports.tree) }
    var error by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    fun setTree(uri: Uri?) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { exports.setTree(uri) }
                tree = exports.tree
                error = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) setTree(it) }
    SectionTitle(uiText(R.string.fuyu_page_export_folder))
    ListItem(headlineContent = { Text(uiText(R.string.fuyu_page_export_folder)) },
        supportingContent = { Text(folderLabel(tree) ?: uiText(R.string.fuyu_system_gallery)) },
        leadingContent = { SettingsIcon(Icons.Default.PhotoLibrary) }, modifier = Modifier.settingsAnchor(R.string.fuyu_page_export_folder).clickable { choose = true })
    val accessible = tree?.let { raw ->
        context.contentResolver.persistedUriPermissions.any { it.uri.toString() == raw && it.isReadPermission && it.isWritePermission }
    } ?: true
    if (!accessible || error) {
        Text(uiText(R.string.storage_access_error), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { picker.launch(tree?.let(Uri::parse)) }, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(uiText(R.string.storage_reconnect))
        }
    }
    if (choose) FuyuAlertDialog(onDismissRequest = { choose = false }, title = { Text(uiText(R.string.fuyu_page_export_folder)) },
        text = { Column {
            TextButton(onClick = { choose = false; setTree(null) }) { Text(uiText(R.string.fuyu_system_gallery)) }
            TextButton(onClick = { choose = false; picker.launch(tree?.let(Uri::parse)) }) { Text(uiText(R.string.port_choose_folder)) }
        } }, confirmButton = { TextButton(onClick = { choose = false }) { Text(uiText(R.string.action_cancel)) } })
}
