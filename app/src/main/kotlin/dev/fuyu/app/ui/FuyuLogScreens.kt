// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.settings.SettingsScaffold
import dev.fuyu.app.uiText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatDiagnostic(entry: DiagnosticEntry): String {
    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(entry.time))
    val level = entry.level?.name ?: uiText(R.string.port_legacy)
    val source = entry.subsystem.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
    return sanitizeDiagnostic("$time $level$source " + entry.message)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogPage(vm: MangaViewModel, network: Boolean, back: () -> Unit) {
    val entries by vm.diagnostics.entries.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var minimum by remember { mutableStateOf<DiagnosticLevel?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val log = entries.filter { it.network == network }
    val shown = log.filter { minimum == null || it.level != null && it.level >= minimum!! }
    val export = log.joinToString("\n") { formatDiagnostic(it) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(uiText(if (network) R.string.fuyu_network_log else R.string.ui_389),
                maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
            actions = {
                IconButton(enabled = log.isNotEmpty(), onClick = { clipboard.setText(AnnotatedString(export)) }) {
                    Icon(Icons.Default.ContentCopy, uiText(R.string.ui_093))
                }
                IconButton(enabled = log.isNotEmpty(), onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, export.take(200000))
                    runCatching { context.startActivity(Intent.createChooser(send, uiText(R.string.action_share))) }
                }) { Icon(Icons.Default.Share, uiText(R.string.action_share)) }
                IconButton(enabled = log.isNotEmpty(), onClick = { confirm = true }) { Icon(Icons.Default.Delete, uiText(R.string.ui_094)) }
            })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to R.string.fuyu_all, DiagnosticLevel.INFO to R.string.port_info,
                    DiagnosticLevel.WARN to R.string.port_warn, DiagnosticLevel.ERROR to R.string.port_error).forEach { (level, label) ->
                    FilterChip(selected = minimum == level, onClick = { minimum = level }, label = { Text(uiText(label)) })
                }
            }
            if (shown.isEmpty()) Text(uiText(R.string.fuyu_log_empty), Modifier.padding(16.dp))
            else LazyColumn(Modifier.fillMaxSize()) {
                items(shown) { entry ->
                    val color = when (entry.level) {
                        DiagnosticLevel.ERROR -> MaterialTheme.colorScheme.error
                        DiagnosticLevel.WARN -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    SelectionContainer {
                        Text(formatDiagnostic(entry), color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }
    }
    if (confirm) FuyuAlertDialog(onDismissRequest = { confirm = false }, title = { Text(uiText(R.string.ui_094)) },
        confirmButton = { TextButton(onClick = { vm.diagnostics.clear(network); confirm = false }) { Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.action_cancel)) } })
}

@Composable
internal fun CrashPage(back: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var reports by remember { mutableStateOf(CrashJournal.read(context)) }
    var confirm by remember { mutableStateOf(false) }
    SettingsScaffold(uiText(R.string.fuyu_crash_log), back, actions = {
        IconButton(enabled = reports.isNotEmpty(), onClick = {
            clipboard.setText(AnnotatedString(reports.joinToString("\n\n") { sanitizeDiagnostic(it) }.take(200000)))
        }) { Icon(Icons.Default.ContentCopy, uiText(R.string.ui_093)) }
        IconButton(enabled = reports.isNotEmpty(), onClick = { confirm = true }) { Icon(Icons.Default.Delete, uiText(R.string.ui_094)) }
    }) {
        if (reports.isEmpty()) Text(uiText(R.string.fuyu_log_empty), Modifier.padding(16.dp))
        reports.forEach { report ->
            SelectionContainer {
                Text(sanitizeDiagnostic(report), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace)
            }
        }
    }
    if (confirm) FuyuAlertDialog(onDismissRequest = { confirm = false }, title = { Text(uiText(R.string.ui_094)) },
        confirmButton = { TextButton(onClick = { CrashJournal.clear(context); reports = emptyList(); confirm = false }) {
            Text(uiText(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.action_cancel)) } })
}
