package dev.sakura.app.ui.translation

import dev.sakura.app.ui.SakuraTonalButton

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.koin.androidx.compose.koinViewModel

/** Что показывать в карточке состояния перевода текущей главы. */
data class TranslationStatus(
    val running: Boolean = false,
    val text: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val hasTranslation: Boolean = false,
    val showing: Boolean = false,
    val error: String? = null,
    val fromCache: Boolean = false,
    val canStart: Boolean = true,
    val attempted: Boolean = false,
    val legacy: Boolean = false,
    val phase: dev.sakura.app.data.TranslationPhase? = null,
    val chapterTitle: String = "",
)

/** Экран перевода текущей главы. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationSheet(
    status: TranslationStatus,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onShow: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    novelKey: String? = null,
    vm: TranslationUiViewModel = koinViewModel(),
) {
    dev.sakura.app.ui.settings.SettingsScaffold(uiText(R.string.ui_010), onDismiss) {
        TranslationPanels(vm, novelKey) {
            StatusCard(status, onStart, onStop, onShow)
        }
    }
}

@Composable
private fun StatusCard(st: TranslationStatus, onStart: () -> Unit, onStop: () -> Unit, onShow: (Boolean) -> Unit) {
    val incomplete = (st.attempted || st.hasTranslation) && st.total > 0 && st.done < st.total
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(uiText(R.string.ui_157), style = MaterialTheme.typography.titleMedium)
        if (st.chapterTitle.isNotBlank()) Text(st.chapterTitle, style = MaterialTheme.typography.bodyMedium)
        Text(
            when {
                st.error != null -> uiText(R.string.ui_158, st.error)
                st.phase == dev.sakura.app.data.TranslationPhase.CANCELLED -> uiText(R.string.operation_cancelled)
                st.phase == dev.sakura.app.data.TranslationPhase.ERROR -> uiText(R.string.operation_error)
                st.running && st.phase != null -> dev.sakura.app.data.TranslationOperation(st.phase, st.done, st.total).description()
                st.running -> st.text ?: uiText(R.string.ui_159)
                st.legacy -> uiText(R.string.translation_legacy)
                incomplete -> uiText(R.string.translation_incomplete)
                st.hasTranslation && st.fromCache -> uiText(R.string.ui_161)
                st.hasTranslation -> uiText(R.string.ui_162)
                else -> uiText(R.string.ui_163)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (st.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (st.running) {
            if (st.phase == dev.sakura.app.data.TranslationPhase.TEXT && st.total > 0) LinearProgressIndicator(progress = { (st.done.toFloat() / st.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (st.running) {
                Button(onClick = onStop, enabled = st.phase?.cancellable != false, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Stop, null)
                    Text(uiText(R.string.operation_cancel), modifier = Modifier.padding(start = 8.dp))
                }
            } else {
                Button(onClick = onStart, enabled = st.canStart, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.PlayArrow, null)
                    Text(uiText(when { incomplete -> R.string.translation_continue; st.hasTranslation -> R.string.ui_165; else -> R.string.ui_166 }), modifier = Modifier.padding(start = 8.dp))
                }
            }
            SakuraTonalButton(onClick = { onShow(!st.showing) }, enabled = st.hasTranslation, modifier = Modifier.weight(1f)) {
                Icon(if (st.showing) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                Text(if (st.showing) uiText(R.string.ui_119) else uiText(R.string.ui_121), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Общие настройки перевода без действий над текущей главой. */
@Composable
fun TranslationSettingsPage(onBack: () -> Unit, vm: TranslationUiViewModel = koinViewModel()) {
    dev.sakura.app.ui.settings.SettingsScaffold(uiText(R.string.ui_004), onBack) { TranslationPanels(vm) }
}
