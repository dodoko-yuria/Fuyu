package dev.sakura.app.ui

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.plugin.NetEntry
import dev.sakura.plugin.NetworkLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Журнал последних запросов плагинов: статус, время, URL и начало ответа при ошибке. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkLogScreen(onBack: () -> Unit) {
    val entries by NetworkLog.entries.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiText(R.string.ui_091), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = {
                    IconButton(onClick = {
                        clipboard.setText(AnnotatedString(entries.joinToString("\n\n") { describe(it, fmt) }))
                    }) { Icon(Icons.Default.ContentCopy, uiText(R.string.ui_093)) }
                    IconButton(onClick = { NetworkLog.clear() }) { Icon(Icons.Default.Delete, uiText(R.string.ui_094)) }
                },
            )
        },
    ) { pad ->
        if (entries.isEmpty()) {
            Text(uiText(R.string.ui_095), modifier = Modifier.padding(pad).padding(16.dp))
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                itemsIndexed(entries) { _, e ->
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        val ok = e.status != null && e.status in 200..399
                        Text(
                            "${fmt.format(Date(e.time))}  ${e.method}  ${e.status ?: "ERR"}  ${e.ms} ms  ${e.bytes} B",
                            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(e.url, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        e.contentType?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        e.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        e.snippet?.let { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 6) }
                    }
                }
            }
        }
    }
}

private fun describe(e: NetEntry, fmt: SimpleDateFormat) = buildString {
    append("${fmt.format(Date(e.time))} ${e.method} ${e.status ?: "ERR"} ${e.ms}ms ${e.bytes}B\n${e.url}")
    e.contentType?.let { append("\n$it") }
    e.error?.let { append("\n$it") }
    e.snippet?.let { append("\n$it") }
}
