// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.MangaStage
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.ShelfEntry
import dev.fuyu.app.ui.library.LibraryAppearanceDialog
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuHistory(vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit, onSources: () -> Unit, onGlobalSearch: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_library_view", 0) }
    val all by vm.entries.collectAsStateWithLifecycle()
    var columns by remember { mutableIntStateOf(prefs.getInt("columns", 0).coerceIn(0, 6)) }
    var listMode by remember { mutableStateOf(prefs.getBoolean("list", false)) }
    ObserveLibraryAppearance(prefs) {
        columns = prefs.getInt("columns", 0).coerceIn(0, 6)
        listMode = prefs.getBoolean("list", false)
    }
    var menu by remember { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(false) }
    var sortDialog by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(prefs.getInt("history_sort", 0).coerceIn(0, 2)) }
    var membership by rememberSaveable { mutableIntStateOf(prefs.getInt("history_membership", 0).coerceIn(0, 2)) }
    var readFilter by rememberSaveable { mutableIntStateOf(prefs.getInt("history_read_filter", 0).coerceIn(0, 2)) }
    var downloadFilter by rememberSaveable { mutableIntStateOf(prefs.getInt("history_download_filter", 0).coerceIn(0, 2)) }
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val downloaded = remember(downloads) { downloads.mapTo(hashSetOf()) { it.entry.key } }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var actionsOpen by remember { mutableStateOf(false) }
    var assignOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var downloadDialog by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    val filtered = remember(all, membership, readFilter, downloadFilter, downloaded) {
        all.filter { it.lastRead > 0 && (membership == 0 || it.favorite == (membership == 1)) &&
            (readFilter == 0 || if (readFilter == 1) it.finished else it.unread > 0) &&
            (downloadFilter == 0 || (it.key in downloaded) == (downloadFilter == 1)) }
    }
    val groups = remember(filtered, sort) {
        if (sort == 2) listOf(0L to filtered.sortedBy { it.title.lowercase(Locale.ROOT) })
        else filtered.sortedBy { it.lastRead }.let { if (sort == 0) it.asReversed() else it }
            .groupBy { dayStart(it.lastRead) }.toList()
    }
    LaunchedEffect(filtered) { selected = selected.intersect(filtered.mapTo(hashSetOf()) { it.key }) }
    BackHandler(enabled = selecting) { selected = emptySet() }
    root {
    Scaffold(
        snackbarHost = { FuyuSnackbarHost(snackbar) },
        topBar = {
            if (selecting) TopAppBar(
                title = { Text(selected.size.toString()) },
                navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                actions = {
                    IconButton(onClick = { deleteOpen = true }) { Icon(Icons.Default.Delete, uiText(R.string.ui_108)) }
                    Box {
                        IconButton(modifier = Modifier.testTag("history-menu"), onClick = { actionsOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                        FuyuDropdownMenu(actionsOpen, { actionsOpen = false }) {
                            val single = all.firstOrNull { it.key == selected.singleOrNull() }
                            DropdownMenuItem(modifier = Modifier.testTag("history-library_download_title"), text = { Text(uiText(R.string.library_download_title)) }, leadingIcon = { Icon(Icons.Default.Download, null) },
                                enabled = selected.isNotEmpty(), onClick = { actionsOpen = false; downloadDialog = true })
                            DropdownMenuItem(modifier = Modifier.testTag("history-category_assign"), text = { Text(uiText(R.string.category_assign)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                onClick = { actionsOpen = false; assignOpen = true })
                            DropdownMenuItem(modifier = Modifier.testTag("history-edit_manga"), text = { Text(uiText(R.string.edit_manga)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                enabled = single != null, onClick = {
                                    actionsOpen = false
                                    single?.let { if (!vm.openSavedAction(it, MangaStage.EDIT)) scope.launch { snackbar.showSnackbar(missing) } }
                                    selected = emptySet()
                                })
                            DropdownMenuItem(modifier = Modifier.testTag("history-migration_title"), text = { Text(uiText(R.string.migration_title)) }, leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                                enabled = single?.favorite == true, onClick = {
                                    actionsOpen = false
                                    single?.let { if (!vm.openSavedAction(it, MangaStage.MIGRATE)) scope.launch { snackbar.showSnackbar(missing) } }
                                    selected = emptySet()
                                })
                            DropdownMenuItem(modifier = Modifier.testTag("history-ui_210"), text = { Text(uiText(R.string.ui_210)) }, leadingIcon = { Icon(Icons.Default.DoneAll, null) },
                                enabled = all.any { it.key in selected && it.unread > 0 }, onClick = { actionsOpen = false; vm.markEntriesRead(selected, true); selected = emptySet() })
                            DropdownMenuItem(modifier = Modifier.testTag("history-ui_211"), text = { Text(uiText(R.string.ui_211)) }, leadingIcon = { Icon(Icons.Default.RemoveDone, null) },
                                enabled = all.any { it.key in selected && it.completedChapters.isNotEmpty() }, onClick = { actionsOpen = false; vm.markEntriesRead(selected, false); selected = emptySet() })
                        }
                    }
                }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) else TopAppBar(title = { WinterBarTitle(uiText(R.string.home_history)) }, actions = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                    FuyuDropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(uiText(R.string.fuyu_global_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                            onClick = { menu = false; onGlobalSearch() })
                        DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                            onClick = { menu = false; sortDialog = true })
                        DropdownMenuItem(text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) },
                            onClick = { menu = false; appearance = true })
                    }
                }
            })
        },
        floatingActionButton = {
            val last = all.filter { it.lastRead > 0 }.maxByOrNull { it.lastRead }
            if (last != null && !selecting) FloatingActionButton(onClick = {
                if (!vm.continueSaved(last)) scope.launch { snackbar.showSnackbar(missing) }
            }) { Icon(Icons.Default.PlayArrow, uiText(R.string.ui_110)) }
        },
    ) { pad ->
        if (all.none { it.lastRead > 0 }) Column(Modifier.padding(pad).fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(uiText(R.string.history_empty), textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onSources) { Text(uiText(R.string.open_sources)) }
        } else if (filtered.isEmpty()) Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(uiText(R.string.history_no_results))
        } else LazyVerticalGrid(
            columns = if (listMode) GridCells.Fixed(1) else if (columns == 0) GridCells.Adaptive(110.dp) else GridCells.Fixed(columns.coerceIn(2, 6)),
            modifier = Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 88.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { (day, list) ->
                if (sort != 2) item(key = "day$day", span = { GridItemSpan(maxLineSpan) }) {
                    Text(dayLabel(day), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
                }
                items(list, key = { it.key }) { e ->
                    HistoryCard(e, vm, listMode, e.key in selected, onClick = {
                        if (selecting) selected = if (e.key in selected) selected - e.key else selected + e.key
                        else if (!vm.openSaved(e)) scope.launch { snackbar.showSnackbar(missing) }
                    }, onLongClick = { selected = selected + e.key })
                }
            }
        }
    }
    }
    if (sortDialog) {
        var order by rememberSaveable { mutableIntStateOf(sort) }
        var members by rememberSaveable { mutableIntStateOf(membership) }
        var read by rememberSaveable { mutableIntStateOf(readFilter) }
        var downloadedDraft by rememberSaveable { mutableIntStateOf(downloadFilter) }
        SortFilterDialog(onDismiss = { sortDialog = false }, onConfirm = {
            sort = order; membership = members; readFilter = read; downloadFilter = downloadedDraft
            prefs.edit().putInt("history_sort", sort).putInt("history_membership", membership)
                .putInt("history_read_filter", readFilter).putInt("history_download_filter", downloadFilter).apply()
            sortDialog = false
        }) {
            SortFilterRows(listOf(R.string.history_newest, R.string.history_oldest, R.string.history_title), order) { order = it }
            TriStateFilter(R.string.history_in_library, R.string.history_out_library, members) { members = it }
            TriStateFilter(R.string.title_read_filter, R.string.title_unread_filter, read) { read = it }
            TriStateFilter(R.string.fuyu_downloaded, R.string.fuyu_not_downloaded, downloadedDraft) { downloadedDraft = it }
        }
    }
    if (appearance) LibraryAppearanceDialog(columns, listMode,
        onColumns = { columns = it; prefs.edit().putInt("columns", it).apply() },
        onList = { listMode = it; prefs.edit().putBoolean("list", it).apply() }, onDismiss = { appearance = false })
    if (downloadDialog) BatchDownloadDialog(onDismiss = { downloadDialog = false }, onConfirm = { mode, count ->
        vm.downloadEntries(selected, mode, count); downloadDialog = false; selected = emptySet()
    })
    if (assignOpen) BulkCategoryDialog(selected, vm, addToLibrary = true) { assignOpen = false; selected = emptySet() }
    if (deleteOpen) {
        var deleteDownloads by remember { mutableStateOf(false) }
        val removedMessage = uiText(R.string.entries_removed)
        val undoLabel = uiText(R.string.action_undo)
        FuyuAlertDialog(onDismissRequest = { deleteOpen = false }, title = { Text(uiText(R.string.ui_108)) },
            text = { Column {
                Text(uiText(R.string.fuyu_remove_selected, selected.size))
                FuyuCheckRow(uiText(R.string.title_remove_downloads), deleteDownloads) { deleteDownloads = it }
            } },
            confirmButton = { TextButton(onClick = {
                val snapshot = vm.removeEntries(selected, history = true, deleteDownloads = deleteDownloads)
                selected = emptySet(); deleteOpen = false
                scope.launch {
                    if (snackbar.showSnackbar(removedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                        vm.undoRemoval(snapshot)
                }
            }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text(uiText(R.string.action_cancel)) } })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryCard(e: ShelfEntry, vm: MangaViewModel, listMode: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    if (listMode) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                ShelfCover(e, vm, Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                if (e.favorite) HeartBadge(Modifier.align(Alignment.TopEnd).padding(2.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                ItemTitle(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(e.authors.joinToString().ifBlank { e.source }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (e.finished) FinishedBadge(Modifier.padding(4.dp)) else if (e.unread > 0) Text(e.unread.toString())
        }
        return
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .clip(shape)
            .then(
                if (selected) Modifier
                    .border(2.dp, MaterialTheme.colorScheme.primary, shape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp)
    ) {
        Box {
            ShelfCover(
                e, vm, Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            // Выделение видно по рамке и подсветке карточки, поэтому значки не прячем.
            // Слева сверху: сколько глав осталось или значок «книга завершена». Справа сверху: роман в библиотеке.
            if (e.unread > 0) {
                Text(
                    e.unread.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            } else if (e.finished) {
                FinishedBadge(Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            if (e.favorite) HeartBadge(Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        ItemTitle(
            e.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Начало суток (мс) для группировки по датам. */
private fun dayStart(time: Long): Long = Calendar.getInstance().apply {
    timeInMillis = time
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(day: Long): String {
    val today = dayStart(System.currentTimeMillis())
    return when (day) {
        today -> uiText(R.string.ui_113)
        dayStart(today - 1) -> uiText(R.string.ui_114)
        else -> SimpleDateFormat("d MMMM", Locale.getDefault()).format(day)
    }
}
