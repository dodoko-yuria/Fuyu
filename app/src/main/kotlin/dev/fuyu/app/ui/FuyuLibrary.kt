// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.ui.library.LibraryAppearanceDialog
import dev.fuyu.app.ui.settings.SettingsRadioRow
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch

@Composable
internal fun ShelfCover(entry: ShelfEntry, vm: MangaViewModel, modifier: Modifier) {
    val manga = remember(entry) { vm.restore(entry) }
    if (manga != null) dev.fuyu.app.manga.MangaCover(
        manga.copy(title = entry.title, coverUrl = entry.cover, largeCoverUrl = entry.largeCover), vm.coverLoader, modifier)
    else Spacer(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

internal val ShelfEntry.unread: Int get() = (chapterCount - completedChapters.size).coerceAtLeast(0)
internal val ShelfEntry.finished: Boolean get() = chapterCount > 0 && unread == 0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuLibrary(vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit, onSources: () -> Unit, onBookmarks: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_library_view", 0) }
    val cats by vm.categories.collectAsStateWithLifecycle()
    val allEntries by vm.entries.collectAsStateWithLifecycle()
    val busy by vm.checking.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val downloaded = remember(downloads) { downloads.mapTo(hashSetOf()) { it.entry.key } }
    var selectedCat by rememberSaveable { mutableStateOf<String?>(null) }
    val category = cats.visible.find { it.id == selectedCat } ?: cats.visible.first()
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var viewDialog by remember { mutableStateOf(false) }
    var appearanceDialog by remember { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var assigning by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var downloadDialog by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var columns by remember { mutableIntStateOf(prefs.getInt("columns", 0).coerceIn(0, 6)) }
    var listMode by remember { mutableStateOf(prefs.getBoolean("list", false)) }
    var filter by remember { mutableStateOf(LibraryFilter.entries.find { it.name == prefs.getString("filter", null) } ?: LibraryFilter.ALL) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val members = remember(allEntries, cats, category) {
        allEntries.filter { it.favorite && category.id in cats.membership(it.key) }
    }
    val entries = remember(members, category, cats, query, filter, downloaded) {
        val ordered = filterLibrary(sortLibrary(members.filter { it.title.contains(query.trim(), true) }, category.sort), filter, downloaded)
        val pins = cats.pins[category.id].orEmpty().withIndex().associate { it.value to it.index }
        ordered.sortedBy { pins[it.key] ?: Int.MAX_VALUE }
    }
    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting || searchOpen) {
        if (selecting) selected = emptySet() else { searchOpen = false; query = "" }
    }
    LaunchedEffect(entries) { selected = selected.intersect(entries.mapTo(hashSetOf()) { it.key }) }
    if (managing) {
        CategoryManageScreen(vm) { managing = false }
        return
    }
    root {
    Scaffold(
        snackbarHost = { FuyuSnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(selected.size.toString()) },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                    actions = { IconButton(onClick = { selected = entries.mapTo(hashSetOf()) { it.key } }) {
                        Icon(Icons.Default.SelectAll, uiText(R.string.ui_204))
                    } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            } else {
                TopAppBar(
                    title = { if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.library_search)) else Text(uiText(R.string.ui_205)) },
                    navigationIcon = { if (searchOpen) IconButton(onClick = { searchOpen = false; query = "" }) {
                        Icon(Icons.Default.Close, uiText(R.string.ui_107))
                    } },
                    actions = {
                        if (!searchOpen) IconButton(onClick = vm::checkUpdates, enabled = !busy && allEntries.any { it.favorite }) {
                            Icon(Icons.Default.Refresh, uiText(R.string.ui_206))
                        }
                        if (!searchOpen) Box {
                            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_view)) }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.action_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) }, onClick = { menuOpen = false; searchOpen = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) }, onClick = { menuOpen = false; viewDialog = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) }, onClick = { menuOpen = false; appearanceDialog = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.fuyu_bookmarks)) }, leadingIcon = { Icon(Icons.Default.Bookmark, null) }, onClick = { menuOpen = false; onBookmarks() })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_categories)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) }, onClick = { menuOpen = false; managing = true })
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selecting) Surface(color = MaterialTheme.colorScheme.background) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { assigning = true }) { Icon(Icons.AutoMirrored.Filled.Label, uiText(R.string.category_assign)) }
                    IconButton(onClick = {
                        val pins = cats.pins[category.id].orEmpty()
                        val pin = selected.any { it !in pins }
                        selected.filter { (it in pins) != pin }.forEach { vm.togglePin(category.id, it) }
                        selected = emptySet()
                    }) { Icon(Icons.Default.PushPin, uiText(R.string.category_pin)) }
                    IconButton(onClick = { vm.markEntriesRead(selected, true); selected = emptySet() }) { Icon(Icons.Default.DoneAll, uiText(R.string.ui_210)) }
                    IconButton(onClick = { vm.markEntriesRead(selected, false); selected = emptySet() }) { Icon(Icons.Default.RemoveDone, uiText(R.string.ui_211)) }
                    IconButton(onClick = { downloadDialog = true }) { Icon(Icons.Default.Download, uiText(R.string.library_download_title)) }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, uiText(R.string.ui_213)) }
                }
            }
        },
    ) { pad ->
        if (allEntries.none { it.favorite }) {
            Column(Modifier.padding(pad).fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(uiText(R.string.library_empty), textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onSources) { Text(uiText(R.string.open_sources)) }
            }
        } else Column(Modifier.padding(pad).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val visibleCategories = cats.visible
            if (visibleCategories.size > 1) {
                val categoryScroll = rememberLazyListState()
                LaunchedEffect(category.id, visibleCategories) {
                    val index = visibleCategories.indexOfFirst { it.id == category.id }
                    if (index >= 0 && categoryScroll.layoutInfo.visibleItemsInfo.none { it.index == index }) categoryScroll.scrollToItem(index)
                }
                LazyRow(state = categoryScroll, contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visibleCategories, key = { it.id }) { cat ->
                        val active = category.id == cat.id
                        Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                            .selectable(active, role = Role.Tab, onClick = { selectedCat = cat.id })
                            .height(40.dp).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(cat.title(), color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.weight(1f).padding(top = 9.dp))
                            Box(Modifier.fillMaxWidth().height(2.dp).background(
                                if (active) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                    }
                }
            }
            if (entries.isEmpty()) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(uiText(R.string.library_no_results), textAlign = TextAlign.Center)
            } else LazyVerticalGrid(
                columns = if (listMode) GridCells.Fixed(1) else if (columns < 2) GridCells.Adaptive(110.dp) else GridCells.Fixed(columns.coerceIn(2, 6)),
                modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { it.key }) { e ->
                    LibraryCard(e, vm, pinned = e.key in cats.pins[category.id].orEmpty(), listMode = listMode, selected = e.key in selected,
                        onClick = {
                            if (selecting) selected = if (e.key in selected) selected - e.key else selected + e.key
                            else if (!vm.openSaved(e)) scope.launch { snackbar.showSnackbar(missing) }
                        }, onLongClick = { selected = selected + e.key })
                }
            }
        }
    }
    }
    if (viewDialog) {
        var sort by rememberSaveable(category.id) { mutableStateOf(category.sort) }
        var chosenFilter by rememberSaveable { mutableStateOf(filter) }
        SortFilterDialog(onDismiss = { viewDialog = false }, onConfirm = {
            vm.setCategorySort(category, sort); filter = chosenFilter
            prefs.edit().putString("filter", filter.name).apply(); viewDialog = false
        }) {
            SortFilterRows(LibrarySort.entries.map { it.label }, sort.ordinal) { sort = LibrarySort.entries[it] }
            Spacer(Modifier.height(12.dp))
            SortFilterRows(listOf(R.string.filter_all, R.string.filter_unread, R.string.filter_finished, R.string.filter_not_finished,
                R.string.fuyu_downloaded, R.string.fuyu_not_downloaded), chosenFilter.ordinal) {
                chosenFilter = LibraryFilter.entries[it]
            }
        }
    }
    if (appearanceDialog) LibraryAppearanceDialog(columns, listMode,
        onColumns = { columns = it; prefs.edit().putInt("columns", it).apply() },
        onList = { listMode = it; prefs.edit().putBoolean("list", it).apply() }, onDismiss = { appearanceDialog = false })
    if (downloadDialog) BatchDownloadDialog(onDismiss = { downloadDialog = false }, onConfirm = { mode, count ->
        vm.downloadEntries(selected, mode, count); downloadDialog = false; selected = emptySet()
    })
    if (assigning) BulkCategoryDialog(selected, vm) { assigning = false; selected = emptySet() }
    if (deleting) {
        var deleteDownloads by remember { mutableStateOf(false) }
        val removedMessage = uiText(R.string.entries_removed)
        val undoLabel = uiText(R.string.action_undo)
        FuyuAlertDialog(onDismissRequest = { deleting = false }, title = { Text(uiText(R.string.library_remove)) },
            text = { Column {
                Text(uiText(R.string.fuyu_remove_selected, selected.size))
                FuyuCheckRow(uiText(R.string.title_remove_downloads), deleteDownloads) { deleteDownloads = it }
            } },
            confirmButton = { TextButton(onClick = {
                val snapshot = vm.removeEntries(selected, history = false, deleteDownloads = deleteDownloads)
                selected = emptySet(); deleting = false
                scope.launch {
                    if (snackbar.showSnackbar(removedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                        vm.undoRemoval(snapshot)
                }
            }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(uiText(R.string.action_cancel)) } })
    }
}

@Composable
internal fun BulkCategoryDialog(keys: Set<String>, vm: MangaViewModel, onClose: () -> Unit) {
    val cats by vm.categories.collectAsStateWithLifecycle()
    var changes by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    FuyuAlertDialog(onDismissRequest = onClose, title = { Text(uiText(R.string.category_assign)) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(uiText(R.string.fuyu_category_selected, keys.size), style = MaterialTheme.typography.bodySmall)
                cats.categories.filterNot { it.system }.forEach { cat ->
                    val count = keys.count { cat.id in cats.membership(it) }
                    val state = changes[cat.id]?.let { if (it) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off }
                        ?: when (count) {
                            0 -> androidx.compose.ui.state.ToggleableState.Off
                            keys.size -> androidx.compose.ui.state.ToggleableState.On
                            else -> androidx.compose.ui.state.ToggleableState.Indeterminate
                        }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable { changes = changes + (cat.id to (state != androidx.compose.ui.state.ToggleableState.On)) },
                        verticalAlignment = Alignment.CenterVertically) {
                        TriStateCheckbox(state = state, onClick = null)
                        Text(cat.name, Modifier.padding(start = 12.dp))
                    }
                }
                if (changes.isNotEmpty()) TextButton(onClick = { changes = emptyMap() }) { Text(uiText(R.string.settings_reset)) }
            }
        },
        confirmButton = { TextButton(onClick = {
            keys.forEach { key ->
                var ids = cats.assignments[key].orEmpty()
                changes.forEach { (id, checked) -> ids = if (checked) ids + id else ids - id }
                vm.assignCategories(key, ids)
            }
            onClose()
        }) { Text(uiText(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(uiText(R.string.action_cancel)) } })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryCard(e: ShelfEntry, vm: MangaViewModel, pinned: Boolean, listMode: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    if (listMode) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ShelfCover(e, vm, Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
            ItemTitle(e.title, modifier = Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (pinned) Icon(Icons.Default.PushPin, uiText(R.string.pinned_title))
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
            if (pinned) Icon(Icons.Default.PushPin, uiText(R.string.pinned_title), Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp)).padding(2.dp), tint = MaterialTheme.colorScheme.primary)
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

