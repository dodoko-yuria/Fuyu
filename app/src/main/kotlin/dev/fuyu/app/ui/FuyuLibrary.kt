// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuLibrary(vm: MangaViewModel, bottomBar: @Composable () -> Unit, onSources: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_library_view", 0) }
    val state by vm.categories.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val category = state.visible.find { it.id == selected } ?: state.visible.first()
    var menu by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var dialog by rememberSaveable { mutableStateOf("") }
    var managing by rememberSaveable { mutableStateOf(false) }
    var assigning by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<ShelfEntry?>(null) }
    var list by remember { mutableStateOf(prefs.getBoolean("list", false)) }
    var columns by remember { mutableIntStateOf(prefs.getInt("columns", 0).coerceIn(0, 6)) }
    var filter by remember { mutableStateOf(LibraryFilter.entries.find { it.name == prefs.getString("filter", null) } ?: LibraryFilter.ALL) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val missing = uiText(R.string.saved_source_missing)
    val visible = remember(entries, state, category, query, filter) {
        val members = entries.filter { it.favorite && category.id in state.membership(it.key) &&
            it.title.contains(query.trim(), ignoreCase = true) }
        val ordered = filterLibrary(sortLibrary(members, category.sort), filter)
        val pins = state.pins[category.id].orEmpty().withIndex().associate { it.value to it.index }
        ordered.sortedBy { pins[it.key] ?: Int.MAX_VALUE }
    }
    if (managing) {
        CategoryManageScreen(vm) { managing = false }
        return
    }
    BackHandler(enabled = search) { search = false; query = "" }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (search) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        TextField(value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text(uiText(R.string.library_search)) },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus))
                    } else Text(uiText(R.string.home_library))
                },
                navigationIcon = {
                    if (search) IconButton(onClick = { search = false; query = "" }) {
                        Icon(Icons.Default.Close, uiText(R.string.action_close))
                    }
                },
                actions = {
                    if (!search) Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_actions)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(uiText(R.string.action_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                                onClick = { menu = false; search = true })
                            DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                                onClick = { menu = false; dialog = "sort" })
                            DropdownMenuItem(text = { Text(uiText(R.string.library_view)) }, leadingIcon = { Icon(Icons.Default.GridView, null) },
                                onClick = { menu = false; dialog = "view" })
                            DropdownMenuItem(text = { Text(uiText(R.string.library_categories)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                onClick = { menu = false; managing = true })
                        }
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (state.visible.size > 1) {
                val index = state.visible.indexOfFirst { it.id == category.id }.coerceAtLeast(0)
                ScrollableTabRow(selectedTabIndex = index, edgePadding = 8.dp) {
                    state.visible.forEach { cat ->
                        Tab(selected = cat.id == category.id, onClick = { selected = cat.id },
                            text = { Text(cat.title(), maxLines = 1) })
                    }
                }
            }
            if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(uiText(if (entries.none { it.favorite }) R.string.library_empty else R.string.library_no_results))
                        if (entries.none { it.favorite }) Button(onClick = onSources) { Text(uiText(R.string.open_sources)) }
                    }
                }
            } else LazyVerticalGrid(
                columns = if (list) GridCells.Fixed(1) else if (columns < 2) GridCells.Adaptive(110.dp) else GridCells.Fixed(columns.coerceIn(2, 6)),
                modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.key }) { entry ->
                    val manga = remember(entry) { vm.restore(entry) }
                    val open = { if (!vm.openSaved(entry)) scope.launch { snackbar.showSnackbar(missing) }; Unit }
                    LibraryCard(entry, manga, vm, list, entry.key in state.pins[category.id].orEmpty(), open,
                        onAssign = { assigning = entry.key },
                        onPin = { vm.togglePin(category.id, entry.key) },
                        onRemove = { removing = entry })
                }
            }
        }
    }
    if (dialog == "sort") {
        var sort by rememberSaveable(category.id) { mutableStateOf(category.sort) }
        var chosenFilter by rememberSaveable { mutableStateOf(filter) }
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(uiText(R.string.library_sort_filter)) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    SectionTitle(uiText(R.string.library_sort))
                    SortChoices(sort) { sort = it }
                    SectionTitle(uiText(R.string.library_filter))
                    LibraryFilter.entries.forEach { option ->
                        RadioChoice(uiText(option.label), chosenFilter == option) { chosenFilter = option }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                vm.setCategorySort(category, sort); filter = chosenFilter
                prefs.edit().putString("filter", filter.name).apply(); dialog = ""
            }) { Text(uiText(R.string.action_apply)) } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } },
        )
    }
    if (dialog == "view") AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(uiText(R.string.library_view)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !list, onClick = { list = false; prefs.edit().putBoolean("list", false).apply() },
                        label = { Text(uiText(R.string.library_grid)) })
                    FilterChip(selected = list, onClick = { list = true; prefs.edit().putBoolean("list", true).apply() },
                        label = { Text(uiText(R.string.library_list)) })
                }
                if (!list) {
                    Text(if (columns < 2) uiText(R.string.library_auto) else "${uiText(R.string.library_columns)}: $columns")
                    Slider(value = if (columns < 2) 1f else columns.toFloat(), valueRange = 1f..6f, steps = 4,
                        onValueChange = { columns = if (it < 1.5f) 0 else kotlin.math.round(it).toInt().coerceIn(2, 6)
                            prefs.edit().putInt("columns", columns).apply() })
                }
            }
        }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_close)) } })
    assigning?.let { key -> CategoryAssignDialog(key, vm) { assigning = null } }
    removing?.let { entry ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(uiText(R.string.library_remove)) },
            text = { Text(entry.title) },
            confirmButton = { TextButton(onClick = { vm.removeFavorite(entry.key); removing = null }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(uiText(R.string.action_cancel)) } })
    }
}

private val LibraryFilter.label: Int get() = when (this) {
    LibraryFilter.ALL -> R.string.filter_all
    LibraryFilter.UNREAD -> R.string.filter_unread
    LibraryFilter.FINISHED -> R.string.filter_finished
    LibraryFilter.NOT_FINISHED -> R.string.filter_not_finished
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryCard(
    entry: ShelfEntry, manga: org.koitharu.kotatsu.parsers.model.Manga?, vm: MangaViewModel,
    list: Boolean, pinned: Boolean, onOpen: () -> Unit, onAssign: () -> Unit, onPin: () -> Unit, onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val menuContent: @Composable () -> Unit = {
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.library_actions)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(uiText(R.string.category_assign)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                    onClick = { menu = false; onAssign() })
                DropdownMenuItem(text = { Text(uiText(if (pinned) R.string.category_unpin else R.string.category_pin)) },
                    leadingIcon = { Icon(Icons.Default.PushPin, null) }, onClick = { menu = false; onPin() })
                DropdownMenuItem(text = { Text(uiText(R.string.library_remove)) }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = { menu = false; onRemove() })
            }
        }
    }
    if (list) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .combinedClickable(onClick = onOpen, onLongClick = { menu = true }).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val cover = Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        if (manga != null) MangaCover(manga, vm.coverLoader, cover) else Spacer(cover)
        Text(entry.title, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (pinned) Icon(Icons.Default.PushPin, null)
        menuContent()
    } else Column(Modifier.clip(RoundedCornerShape(12.dp))
        .combinedClickable(onClick = onOpen, onLongClick = { menu = true }).padding(4.dp)) {
        Box {
            val cover = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            if (manga != null) MangaCover(manga, vm.coverLoader, cover) else Spacer(cover)
            if (pinned) Icon(Icons.Default.PushPin, null, Modifier.align(Alignment.TopStart).padding(6.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(4.dp)).padding(3.dp), tint = MaterialTheme.colorScheme.primary)
            Box(Modifier.align(Alignment.TopEnd).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(8.dp))) {
                menuContent()
            }
        }
        Text(entry.title, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}
