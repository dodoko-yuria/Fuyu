package dev.sakura.app.ui.library

import dev.sakura.app.ui.SakuraAlertDialog
import androidx.compose.runtime.saveable.rememberSaveable
import dev.sakura.app.ui.NovelTitle
import dev.sakura.app.ui.ToolbarSearch
import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import dev.sakura.app.data.LocalImportCandidate
import dev.sakura.app.data.LocalUpdateChoice
import dev.sakura.app.ui.SakuraCheckRow
import dev.sakura.app.ui.settings.SettingsRadioRow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.FinishedBadge
import dev.sakura.app.ui.coverModel
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onNovel: (pluginId: String, path: String) -> Unit,
    onSources: () -> Unit,
    onBookmarks: () -> Unit,
    onManageCategories: () -> Unit,
    vm: LibraryViewModel = koinViewModel(),
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val screen by vm.screen.collectAsStateWithLifecycle()
    val displayPrefs = remember(context) { context.getSharedPreferences("sakura_novel_prefs", android.content.Context.MODE_PRIVATE) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val defaultSort = remember { displayPrefs.getInt("library_sort", 0).coerceIn(0, 3) }
    var filter by remember { mutableStateOf(displayPrefs.getInt("library_filter", 0)) }
    var columns by remember { mutableStateOf(displayPrefs.getInt("library_columns", 0)) }
    var listMode by remember { mutableStateOf(displayPrefs.getBoolean("library_list", false)) }
    androidx.compose.runtime.DisposableEffect(displayPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "library_columns") columns = displayPrefs.getInt(key, 0)
            if (key == "library_list") listMode = displayPrefs.getBoolean(key, false)
        }
        displayPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { displayPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var viewDialog by remember { mutableStateOf(false) }
    var appearanceDialog by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var searchOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val (cats, selectedCat, total, allEntries) = screen
    val sort = cats.categories.firstOrNull { it.id == selectedCat }?.sort ?: defaultSort
    val busy by vm.busy.collectAsStateWithLifecycle()
    val downloadedNovels: Set<String> = if (filter == 1 || filter == 4) {
        val downloaded by vm.downloadedKeys.collectAsStateWithLifecycle()
        remember(downloaded) {
            downloaded.mapTo(HashSet()) { key ->
                val second = key.indexOf('|', key.indexOf('|') + 1)
                if (second < 0) key else key.substring(0, second)
            }
        }
    } else emptySet()
    val pins = selectedCat?.let { cats.pins[it] }.orEmpty()
    val ordered = remember(allEntries, sort, pins) {
        val sorted = when (sort) {
            1 -> allEntries.map { it to it.title.lowercase() }.sortedBy { it.second }.map { it.first }
            2 -> allEntries.sortedByDescending { if (it.item.chapterCount > 0) (it.item.chapterCount - it.unread).toFloat() / it.item.chapterCount else 0f }
            3 -> allEntries.sortedByDescending { it.item.addedAt }
            else -> allEntries
        }
        if (pins.isEmpty()) sorted else {
            val order = pins.withIndex().associate { it.value to it.index }
            sorted.sortedBy { order[it.key] ?: Int.MAX_VALUE }
        }
    }
    val entries = remember(ordered, query, filter, downloadedNovels) {
        val search = query.trim()
        if (search.isEmpty() && filter == 0) ordered else ordered.filter { entry ->
            entry.title.contains(search, ignoreCase = true) && when (filter) {
                1 -> entry.key in downloadedNovels
                2 -> entry.unread > 0
                3 -> entry.finished
                4 -> entry.key !in downloadedNovels
                5 -> !entry.finished
                else -> true
            }
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(vm) {
        vm.undoActions.collectLatest { action ->
            if (snackbar.showSnackbar(action.message, actionLabel = uiText(R.string.undo_action), duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) action.undo()
        }
    }
    val importPicker = rememberLocalImportPicker(onImported = { id ->
        onNovel(dev.sakura.plugin.LocalNovelSource.ID, id)
    }, onError = { snackbar.showSnackbar(context.getString(R.string.import_error)) })
    val importing = importPicker.importing

    // Selection keys and active action dialogs.
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val selecting = selected.isNotEmpty()
    var assigning by remember { mutableStateOf(false) }
    var confirmDownload by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = selecting || searchOpen) {
        when {
            selecting -> selected = emptySet()
            searchOpen -> { searchOpen = false; query = "" }
        }
    }
    // Drop selection keys that no longer belong to the current list.
    LaunchedEffect(entries, assigning) {
        if (!assigning && selected.isNotEmpty()) {
            selected = selected.intersect(entries.mapTo(HashSet()) { it.key })
        }
    }

    Scaffold(
        snackbarHost = { dev.sakura.app.ui.SakuraSnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(selected.size.toString()) },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                    actions = {
                        IconButton(onClick = { selected = entries.map { it.key }.toSet() }) { Icon(Icons.Default.SelectAll, uiText(R.string.ui_204)) }
                    },
                )
            } else {
                TopAppBar(
                    title = { if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.library_search)) else Text(uiText(R.string.ui_205)) },
                    navigationIcon = { if (searchOpen) IconButton(onClick = { searchOpen = false; query = "" }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                    actions = {
                        if (!searchOpen) IconButton(onClick = vm::checkUpdates, enabled = busy == null && total > 0) { Icon(Icons.Default.Refresh, uiText(R.string.ui_206)) }
                        Box {
                            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_view)) }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.search_action)) }, leadingIcon = { Icon(Icons.Default.Search, null) }, onClick = { menuOpen = false; searchOpen = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.sort_filters)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) }, onClick = { menuOpen = false; viewDialog = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.import_epub_fb2)) }, leadingIcon = { Icon(Icons.Default.Add, null) }, enabled = !importing, onClick = { menuOpen = false; importPicker.open() })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) }, onClick = { menuOpen = false; appearanceDialog = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.ui_207)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) }, onClick = { menuOpen = false; onManageCategories() })
                                DropdownMenuItem(text = { Text(uiText(R.string.all_bookmarks)) }, leadingIcon = { Icon(Icons.Default.Bookmark, null) }, onClick = { menuOpen = false; onBookmarks() })
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selecting) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        IconButton(onClick = { assigning = true }) { Icon(Icons.AutoMirrored.Filled.Label, uiText(R.string.ui_208)) }
                        IconButton(enabled = selectedCat != null, onClick = { vm.togglePin(selectedCat, entries.mapNotNull { it.key.takeIf(selected::contains) }) }) { Icon(Icons.Default.PushPin, uiText(R.string.ui_209)) }
                        IconButton(onClick = { vm.markRead(selected, true) }) { Icon(Icons.Default.DoneAll, uiText(R.string.ui_210)) }
                        IconButton(onClick = { vm.markRead(selected, false) }) { Icon(Icons.Default.RemoveDone, uiText(R.string.ui_211)) }
                        if (selected.any { key -> allEntries.any { it.key == key && it.item.pluginId != dev.sakura.plugin.LocalNovelSource.ID } }) {
                            IconButton(onClick = { confirmDownload = true }) { Icon(Icons.Default.Download, uiText(R.string.ui_212)) }
                        }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, uiText(R.string.ui_213)) }
                    }
                }
            }
        },
    ) { pad ->
        if (screen.loading) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (total == 0) {
            Column(
                modifier = Modifier.padding(pad).fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    uiText(R.string.ui_214),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onSources) { Text(uiText(R.string.ui_112)) }
            }
        } else {
            Column(Modifier.padding(pad).fillMaxSize()) {
                busy?.let { label ->
                    Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val visibleCategories = remember(cats.categories, cats.hidden) {
                    cats.categories.filterNot { it.id in cats.hidden }
                }
                if (visibleCategories.size > 1) {
                    val categoryScroll = rememberLazyListState()
                    LaunchedEffect(selectedCat, visibleCategories) {
                        val index = visibleCategories.indexOfFirst { it.id == selectedCat }
                        if (index < 0) return@LaunchedEffect
                        if (categoryScroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                            categoryScroll.scrollToItem(index)
                        }
                    }
                    LazyRow(
                        state = categoryScroll,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(visibleCategories, key = { it.id }) { category ->
                            val active = selectedCat == category.id
                            Column(
                                Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                                    .selectable(active, role = Role.Tab, onClick = { vm.selectCategory(category.id) })
                                    .height(40.dp).padding(horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(category.displayName, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1, modifier = Modifier.weight(1f).padding(top = 9.dp))
                                Box(Modifier.fillMaxWidth().height(2.dp).background(
                                    if (active) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                    RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                            }
                        }
                    }
                }
                if (entries.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(uiText(R.string.ui_216), textAlign = TextAlign.Center)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = if (listMode) GridCells.Fixed(1) else if (columns == 0) GridCells.Adaptive(110.dp) else GridCells.Fixed(columns.coerceIn(2, 6)),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(entries, key = { it.key }) { e ->
                            LibraryCard(
                                e,
                                listMode = listMode,
                                selected = e.key in selected,
                                pinned = e.key in pins,
                                onClick = {
                                    if (selecting) selected = if (e.key in selected) selected - e.key else selected + e.key
                                    else onNovel(e.item.pluginId, e.item.path)
                                },
                                onLongClick = { selected = selected + e.key },
                            )
                        }
                    }
                }
            }
        }
    }

    if (viewDialog) {
        var selectedSort by rememberSaveable { mutableStateOf(sort) }
        var selectedFilter by rememberSaveable { mutableStateOf(filter) }
        dev.sakura.app.ui.SortFilterDialog(
            onDismiss = { viewDialog = false },
            onConfirm = {
                vm.setCategorySort(selectedCat, selectedSort); filter = selectedFilter
                displayPrefs.edit().putInt("library_filter", filter).apply()
                viewDialog = false
            },
        ) {
            dev.sakura.app.ui.SortFilterRows(listOf(R.string.library_recent, R.string.library_title_sort,
                R.string.library_progress_sort, R.string.library_added_sort), selectedSort) { selectedSort = it }
            Spacer(Modifier.height(12.dp))
            dev.sakura.app.ui.SortFilterRows(listOf(R.string.library_all, R.string.library_downloaded,
                R.string.library_unread, R.string.library_finished, R.string.library_not_downloaded,
                R.string.library_not_finished), selectedFilter) { selectedFilter = it }
        }
    }

    if (appearanceDialog) {
        LibraryAppearanceDialog(columns, listMode, onColumns = { columns = it; displayPrefs.edit().putInt("library_columns", it).apply() },
            onList = { listMode = it; displayPrefs.edit().putBoolean("library_list", it).apply() },
            onDismiss = { appearanceDialog = false })
    }

    if (assigning) {
        BulkCategoryDialog(
            title = uiText(R.string.ui_217, selected.size),
            keys = selected, state = cats,
            onSave = { changes -> vm.applyCategories(selected, changes); assigning = false; selected = emptySet() },
            onDismiss = { assigning = false },
        )
    }
    if (confirmDownload) {
        BatchDownloadDialog(
            onDismiss = { confirmDownload = false },
            onConfirm = { mode, count ->
                vm.download(selected, mode, count)
                confirmDownload = false
                selected = emptySet()
            },
        )
    }
    if (confirmDelete) {
        var wholeLibrary by rememberSaveable { mutableStateOf(false) }
        if (!wholeLibrary && selectedCat != null && selectedCat != dev.sakura.app.data.ALL_LIBRARY_ID) {
            SakuraAlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(uiText(R.string.category_remove_novels)) },
                text = {
                    Column {
                        Text(uiText(R.string.category_remove_novels_hint))
                        TextButton(onClick = { wholeLibrary = true }) { Text(uiText(R.string.category_other_removal)) }
                    }
                },
                confirmButton = { TextButton(onClick = {
                    vm.removeFromCategory(selectedCat, selected); confirmDelete = false; selected = emptySet()
                }) { Text(uiText(R.string.library_action_ok)) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(uiText(R.string.ui_103)) } },
            )
            // The explicit secondary action opens the existing library/download removal dialog.
        } else LibraryDeleteDialog(
            hasLocal = vm.hasLocal(selected),
            onDismiss = { confirmDelete = false },
            onConfirm = { fromLibrary, downloads ->
                vm.delete(selected, fromLibrary, downloads)
                confirmDelete = false
                selected = emptySet()
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryCard(e: LibraryEntry, pinned: Boolean, listMode: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    if (listMode) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(coverModel(e.customCover, e.item.cover, e.item.imageHeaders), Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
            NovelTitle(e.title, modifier = Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            CoverImage(
                model = coverModel(e.customCover, e.item.cover, e.item.imageHeaders),
                modifier = Modifier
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
        NovelTitle(
            e.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Only the draft selection changes here; importer retains the existing publication transaction. */
@Composable
internal fun LocalBookUpdateDialog(
    candidates: List<LocalImportCandidate>,
    onDismiss: () -> Unit,
    onConfirm: (LocalUpdateChoice?) -> Unit,
) {
    if (candidates.isEmpty()) return
    var selected by remember(candidates) { mutableStateOf<String?>(candidates.firstOrNull { it.preferred }?.id) }
    var submitted by remember(candidates) { mutableStateOf(false) }
    var overwrite by remember(candidates) { mutableStateOf(false) }
    val book = candidates.firstOrNull { it.id == selected } ?: candidates.first()
    val resultCount = if (selected == null || overwrite) book.newCount else book.oldCount + book.appendedCount
    SakuraAlertDialog(
        onDismissRequest = { if (!submitted) onDismiss() },
        title = { Text(uiText(R.string.local_update_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (selected != null) {
                    Text(book.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(book.oldCount.toString(), style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(uiText(R.string.local_update_before), style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(resultCount.toString(), style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                            Text(uiText(R.string.local_update_after), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val difference = resultCount - book.oldCount
                    val changeLabel = when {
                        difference > 0 -> pluralStringResource(R.plurals.local_update_added, difference, difference)
                        difference < 0 -> pluralStringResource(R.plurals.local_update_removed, -difference, -difference)
                        else -> uiText(R.string.local_update_same_count)
                    }
                    Text(changeLabel,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(uiText(R.string.local_update_separate_count, book.newCount), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.selectableGroup()) {
                    candidates.forEach { candidate ->
                        val label = if (candidates.size == 1) uiText(R.string.local_update_action) else {
                            val description = uiText(R.string.local_update_candidate, candidate.title, candidate.oldCount,
                                if (overwrite) candidate.newCount else candidate.oldCount + candidate.appendedCount)
                            if (candidates.count { it.title == candidate.title && it.oldCount == candidate.oldCount &&
                                    (if (overwrite) it.newCount else it.oldCount + it.appendedCount) ==
                                    (if (overwrite) candidate.newCount else candidate.oldCount + candidate.appendedCount) } > 1) "$description · ${candidate.id.takeLast(12)}"
                            else description
                        }
                        SettingsRadioRow(label, selected == candidate.id, enabled = !submitted) { selected = candidate.id }
                    }
                    SettingsRadioRow(uiText(R.string.local_update_separate), selected == null, enabled = !submitted) { selected = null }
                }
                if (selected != null) {
                    SakuraCheckRow(uiText(R.string.local_update_overwrite), overwrite, enabled = !submitted) { overwrite = it }
                    Text(uiText(if (overwrite) R.string.local_update_explanation else R.string.local_update_append_explanation),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!book.matchedUuid) Text(uiText(R.string.local_update_manual_warning),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(enabled = !submitted, onClick = {
            if (!submitted) {
                submitted = true
                onConfirm(selected?.let { LocalUpdateChoice(it, overwrite) })
            }
        }) { Text(uiText(R.string.library_action_ok)) } },
        dismissButton = { TextButton(enabled = !submitted, onClick = onDismiss) { Text(uiText(R.string.ui_103)) } },
    )
}
