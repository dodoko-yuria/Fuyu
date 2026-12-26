package dev.sakura.app.ui.settings

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.LogLevel

/** Журнал приложения: записи от новых к старым, фильтр по уровню, копирование, «поделиться», очистка. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLogScreen(onBack: () -> Unit) {
    val entries by AppLog.entries.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var minLevel by remember { mutableStateOf(LogLevel.DEBUG) }
    val shown = remember(entries, minLevel) { entries.filter { it.level >= minLevel }.asReversed() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiText(R.string.ui_389), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = {
                    IconButton(onClick = { clipboard.setText(AnnotatedString(AppLog.exportText())) }) {
                        Icon(Icons.Default.ContentCopy, uiText(R.string.ui_093))
                    }
                    IconButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            // Берём хвост журнала: слишком большой текст система не пропустит через Intent.
                            putExtra(Intent.EXTRA_TEXT, AppLog.exportText().takeLast(200_000))
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(send, uiText(R.string.ui_415))) }
                    }) { Icon(Icons.Default.Share, uiText(R.string.ui_416)) }
                    IconButton(onClick = { AppLog.clear() }) { Icon(Icons.Default.Delete, uiText(R.string.ui_094)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    uiText(R.string.ui_215) to LogLevel.DEBUG,
                    uiText(R.string.ui_417) to LogLevel.INFO,
                    uiText(R.string.ui_418) to LogLevel.WARN,
                    uiText(R.string.ui_419) to LogLevel.ERROR,
                ).forEach { (label, level) ->
                    FilterChip(selected = minLevel == level, onClick = { minLevel = level }, label = { Text(label) })
                }
            }
            if (shown.isEmpty()) {
                Text(
                    uiText(R.string.ui_420),
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(shown) { _, e ->
                        val color = when (e.level) {
                            LogLevel.ERROR -> MaterialTheme.colorScheme.error
                            LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        Text(
                            AppLog.format(e),
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
