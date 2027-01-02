// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import dev.fuyu.app.data.roomPreferences

import android.content.SharedPreferences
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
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
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    if (manga != null) {
        val base = manga.copy(title = entry.title, coverUrl = entry.cover, largeCoverUrl = entry.largeCover)
        dev.fuyu.app.manga.MangaCover(remember(base, overrides) { vm.displayManga(base, overrides) }, vm.coverLoader, modifier)
    }
    else Spacer(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

internal val ShelfEntry.unread: Int get() = (chapterCount - completedChapters.size).coerceAtLeast(0)
internal val ShelfEntry.finished: Boolean get() = chapterCount > 0 && unread == 0

@Composable
internal fun ObserveLibraryAppearance(prefs: SharedPreferences, onChange: () -> Unit) {
    val callback by rememberUpdatedState(onChange)
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "columns" || key == "list") callback()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuLibrary(vm: MangaViewModel, root: @Composable (content: @Composable () -> Unit) -> Unit, onSources: () -> Unit, onBookmarks: () -> Unit) {
    val context = LocalContext.current
    val importFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::importLocalFolder) }
    val importArchive = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importLocalArchive) }
    val prefs = remember(context) { context.roomPreferences("fuyu_library_view") }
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
    ObserveLibraryAppearance(prefs) {
        columns = prefs.getInt("columns", 0).coerceIn(0, 6)
        listMode = prefs.getBoolean("list", false)
    }
    var filter by remember { mutableStateOf(LibraryFilter.entries.find { it.name == prefs.getString("filter", null) } ?: LibraryFilter.ALL) }
    var localFilter by remember { mutableStateOf(LocalFilter.entries.find { it.name == prefs.getString("localFilter", null) } ?: LocalFilter.ALL) }
    val localKinds by produceState<Map<Long, LocalKind>>(emptyMap(), allEntries) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            allEntries.filter { it.source == LocalMangaSource.name }.mapNotNull { entry ->
                vm.localKind(entry.id)?.let { entry.id to it }
            }.toMap()
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val members = remember(allEntries, cats, category) {
        allEntries.filter { it.favorite && category.id in cats.membership(it.key) }
    }
    val entries = remember(members, category, cats, query, filter, downloaded, localFilter, localKinds) {
        val ordered = filterLibrary(sortLibrary(members.filter {
            it.title.contains(query.trim(), true) && acceptsLocalKind(localFilter, if (it.source == LocalMangaSource.name) localKinds[it.id] else null)
        }, category.sort), filter, downloaded)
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
                    title = { if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.library_search)) else AppBarTitle(uiText(R.string.ui_205)) },
                    navigationIcon = { if (searchOpen) IconButton(onClick = { searchOpen = false; query = "" }) {
                        Icon(Icons.Default.Close, uiText(R.string.ui_107))
                    } },
                    actions = {
                        if (!searchOpen) IconButton(onClick = vm::checkUpdates, enabled = !busy && allEntries.any { it.favorite }) {
                            Icon(Icons.Default.Refresh, uiText(R.string.ui_206))
                        }
                        if (!searchOpen) Box {
                            IconButton(modifier = Modifier.testTag("library-menu"), onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_view)) }
                            FuyuDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.kt_import_archive)) }, leadingIcon = { Icon(Icons.Default.FileOpen, null) },
                                    onClick = { menuOpen = false; importArchive.launch(arrayOf("*/*")) })
                                DropdownMenuItem(text = { Text(uiText(R.string.import_folder)) }, leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                    onClick = { menuOpen = false; importFolder.launch(null) })
                                DropdownMenuItem(modifier = Modifier.testTag("library-action_search"), text = { Text(uiText(R.string.action_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) }, onClick = { menuOpen = false; searchOpen = true })
                                DropdownMenuItem(modifier = Modifier.testTag("library-library_sort_filter"), text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) }, onClick = { menuOpen = false; viewDialog = true })
                                DropdownMenuItem(modifier = Modifier.testTag("library-library_view"), text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) }, onClick = { menuOpen = false; appearanceDialog = true })
                                DropdownMenuItem(modifier = Modifier.testTag("library-library_categories"), text = { Text(uiText(R.string.library_categories)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) }, onClick = { menuOpen = false; managing = true })
                                DropdownMenuItem(modifier = Modifier.testTag("library-fuyu_bookmarks"), text = { Text(uiText(R.string.fuyu_bookmarks)) }, leadingIcon = { Icon(Icons.Default.Bookmark, null) }, onClick = { menuOpen = false; onBookmarks() })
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
                TextButton(onClick = { importArchive.launch(arrayOf("*/*")) }) { Text(uiText(R.string.kt_import_archive)) }
                TextButton(onClick = { importFolder.launch(null) }) { Text(uiText(R.string.import_folder)) }
            }
        } else Column(Modifier.padding(pad).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (localKinds.isNotEmpty() || localFilter != LocalFilter.ALL) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalFilter.entries.forEach { option ->
                    FilterChip(selected = localFilter == option, onClick = {
                        localFilter = option
                        prefs.edit().putString("localFilter", option.name).apply()
                    }, label = { Text(uiText(when (option) {
                        LocalFilter.ALL -> R.string.local_all
                        LocalFilter.BOOKS -> R.string.local_books
                        LocalFilter.COMICS -> R.string.local_comics
                    })) })
                }
            }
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
internal fun BulkCategoryDialog(keys: Set<String>, vm: MangaViewModel, addToLibrary: Boolean = false, onClose: () -> Unit) {
    val cats by vm.categories.collectAsStateWithLifecycle()
    var included by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var excluded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        FuyuDialog(onDismissRequest = { managing = false }, properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            CategoryManageScreen(vm) { managing = false }
        }
        return
    }
    FuyuAlertDialog(onDismissRequest = onClose, title = { Text(uiText(R.string.fuyu_category_selected, keys.size)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(cats.categories.filterNot { it.system }, key = { it.id }) { cat ->
                    val count = keys.count { cat.id in cats.membership(it) }
                    val state = when {
                        cat.id in included -> androidx.compose.ui.state.ToggleableState.On
                        cat.id in excluded -> androidx.compose.ui.state.ToggleableState.Off
                        count == 0 -> androidx.compose.ui.state.ToggleableState.Off
                        count == keys.size -> androidx.compose.ui.state.ToggleableState.On
                        else -> androidx.compose.ui.state.ToggleableState.Indeterminate
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable {
                            val enable = state != androidx.compose.ui.state.ToggleableState.On
                            included = ArrayList(if (enable) included + cat.id else included - cat.id)
                            excluded = ArrayList(if (enable) excluded - cat.id else excluded + cat.id)
                        }, verticalAlignment = Alignment.CenterVertically) {
                        TriStateCheckbox(state = state, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
                        Text(cat.name, Modifier.weight(1f))
                    }
                }
                item { TextButton(onClick = { managing = true }) { Text(uiText(R.string.category_manage_title)) } }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (addToLibrary && included.isNotEmpty()) vm.addFavorites(keys)
            keys.forEach { key ->
                var ids = cats.assignments[key].orEmpty()
                included.forEach { ids = ids + it }
                excluded.forEach { ids = ids - it }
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
            if (pinned) Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PushPin, uiText(R.string.pinned_title), Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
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

