package dev.sakura.app.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.R
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.uiText
import kotlin.math.roundToInt
import dev.sakura.app.ui.SakuraDialog

@Composable
internal fun MainTabOrderDialog(prefs: AppThemePrefs, onClose: () -> Unit) {
    val order by prefs.tabs.collectAsStateWithLifecycle()
    val rowHeight = 64.dp
    val heightPx = with(LocalDensity.current) { rowHeight.toPx() }
    var dragged by remember { mutableStateOf<String?>(null) }
    var distance by remember { mutableFloatStateOf(0f) }
    val from = order.indexOfFirst { it == dragged }
    val to = if (from < 0) -1 else (from + (distance / heightPx).roundToInt()).coerceIn(order.indices)
    SakuraDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            SettingsScaffold(uiText(R.string.main_tabs_order), onClose) {
                Text(uiText(R.string.main_tabs_drag_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                Box(Modifier.fillMaxWidth().height(rowHeight * order.size)) {
                    order.forEachIndexed { index, route ->
                        key(route) {
                            val shift = when {
                                from < 0 || index == from -> 0
                                from < to && index in (from + 1)..to -> -1
                                to < from && index in to until from -> 1
                                else -> 0
                            }
                            val animated by animateDpAsState(rowHeight * (index + shift), label = "tab position")
                            val y = if (route == dragged) (rowHeight * index + with(LocalDensity.current) { distance.toDp() }).coerceIn(0.dp, rowHeight * order.lastIndex) else animated
                            val (icon, label) = when (route) {
                                "history" -> Icons.Default.History to R.string.ui_109
                                "library" -> Icons.Default.Favorite to R.string.ui_205
                                "feed" -> Icons.Default.Newspaper to R.string.manga_catalog
                                "plugins" -> Icons.Default.LibraryBooks to R.string.manga_sources
                                else -> Icons.Default.Settings to R.string.ui_192
                            }
                            Surface(modifier = Modifier.offset(y = y).fillMaxWidth().height(rowHeight).zIndex(if (route == dragged) 1f else 0f),
                                color = if (route == dragged) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(8.dp)) {
                                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Icon(icon, null)
                                    Text(uiText(label), Modifier.weight(1f))
                                    Box(Modifier.size(48.dp).pointerInput(route, heightPx) {
                                        detectDragGestures(
                                            onDragStart = { dragged = route; distance = 0f },
                                            onDragCancel = { dragged = null; distance = 0f },
                                            onDragEnd = {
                                                val current = prefs.tabs.value.indexOf(route)
                                                if (current >= 0) prefs.moveTab(current, (current + (distance / heightPx).roundToInt()).coerceIn(0, prefs.tabs.value.lastIndex))
                                                dragged = null; distance = 0f
                                            },
                                            onDrag = { change, amount -> change.consume(); distance += amount.y },
                                        )
                                    }, contentAlignment = Alignment.Center) { Icon(Icons.Default.DragHandle, uiText(R.string.main_tabs_drag_hint)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
