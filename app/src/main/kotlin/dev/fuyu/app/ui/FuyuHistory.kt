// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaCover
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuHistory(vm: MangaViewModel, bottomBar: @Composable () -> Unit, onSources: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_library_view", 0) }
    val entries by vm.entries.collectAsStateWithLifecycle()
    var sort by rememberSaveable { mutableIntStateOf(prefs.getInt("history_sort", 0).coerceIn(0, 2)) }
    var membership by rememberSaveable { mutableIntStateOf(prefs.getInt("history_membership", 0).coerceIn(0, 2)) }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    val groups = remember(entries, sort, membership) {
        val filtered = entries.filter { it.lastRead > 0 && (membership == 0 || it.favorite == (membership == 1)) }
        val ordered = when (sort) {
            1 -> filtered.sortedBy { it.lastRead }
            2 -> filtered.sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
            else -> filtered.sortedByDescending { it.lastRead }
        }
        if (sort == 2) listOf(0L to ordered) else ordered.groupBy {
            Calendar.getInstance().apply {
                timeInMillis = it.lastRead
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }.toList()
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.home_history)) }, actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_actions)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                        onClick = { menu = false; dialog = true })
                }
            }
        })
    }, bottomBar = bottomBar, snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        if (groups.all { it.second.isEmpty() }) Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(uiText(if (entries.none { it.lastRead > 0 }) R.string.history_empty else R.string.history_no_results))
                if (entries.none { it.lastRead > 0 }) Button(onClick = onSources) { Text(uiText(R.string.open_sources)) }
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            groups.forEach { (day, items) ->
                if (sort != 2) item(key = "day:$day") {
                    Text(DateFormat.getDateInstance(DateFormat.MEDIUM, context.resources.configuration.locales[0]).format(Date(day)),
                        Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
                }
                items(items, key = { it.key }) { entry ->
                    val manga = remember(entry) { vm.restore(entry) }
                    ListItem(headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(entry.authors.joinToString().ifBlank { entry.source }) },
                        leadingContent = { if (manga != null) MangaCover(manga, vm.coverLoader, Modifier.size(60.dp, 85.dp)) },
                        modifier = Modifier.clickable {
                            if (!vm.openSaved(entry)) scope.launch { snackbar.showSnackbar(missing) }
                        })
                }
            }
        }
    }
    if (dialog) {
        var order by rememberSaveable { mutableIntStateOf(sort) }
        var members by rememberSaveable { mutableIntStateOf(membership) }
        AlertDialog(onDismissRequest = { dialog = false }, title = { Text(uiText(R.string.library_sort_filter)) },
            text = {
                Column {
                    SectionTitle(uiText(R.string.library_sort))
                    listOf(R.string.history_newest, R.string.history_oldest, R.string.history_title).forEachIndexed { index, label ->
                        RadioChoice(uiText(label), order == index) { order = index }
                    }
                    SectionTitle(uiText(R.string.library_filter))
                    listOf(R.string.filter_all, R.string.history_in_library, R.string.history_out_library).forEachIndexed { index, label ->
                        RadioChoice(uiText(label), members == index) { members = index }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                sort = order; membership = members
                prefs.edit().putInt("history_sort", sort).putInt("history_membership", membership).apply()
                dialog = false
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text(uiText(R.string.action_cancel)) } })
    }
}
