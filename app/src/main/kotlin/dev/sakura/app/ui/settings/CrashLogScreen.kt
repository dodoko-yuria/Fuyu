package dev.sakura.app.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.sakura.app.R
import dev.sakura.app.data.CrashJournal
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CrashLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var reports by remember { mutableStateOf(emptyList<String>()) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(context) { reports = withContext(Dispatchers.IO) { CrashJournal.read(context) } }
    SettingsScaffold(uiText(R.string.crash_log), onBack, actions = {
        IconButton(enabled = reports.isNotEmpty(), onClick = { clipboard.setText(AnnotatedString(reports.joinToString("\n\n").take(200_000))) }) {
            Icon(Icons.Default.ContentCopy, uiText(R.string.ui_093))
        }
        IconButton(enabled = reports.isNotEmpty(), onClick = { confirm = true }) {
            Icon(Icons.Default.Delete, uiText(R.string.ui_094))
        }
    }) {
        if (reports.isEmpty()) Text(uiText(R.string.crash_empty), Modifier.padding(16.dp))
        reports.forEach { report ->
            SelectionContainer { Text(report, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
    if (confirm) SakuraAlertDialog(onDismissRequest = { confirm = false },
        title = { Text(uiText(R.string.crash_clear)) },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch { reports = withContext(Dispatchers.IO) { CrashJournal.clear(context); CrashJournal.read(context) } }
        }) { Text(uiText(R.string.ui_162)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText(R.string.ui_103)) } })
}
