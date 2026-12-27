// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import org.koitharu.kotatsu.parsers.model.Manga

/** The catalog grid and search layout follow Sakura's BrowseScreen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuCatalog(s: MangaState, vm: MangaViewModel, onBack: () -> Unit, onOpenWeb: (String) -> Unit) {
    var text by rememberSaveable(s.source?.name) { mutableStateOf(s.query) }
    var showSort by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val info = grid.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, s.catalog.size, s.loading, s.hasMore) {
        if (nearEnd && s.catalog.isNotEmpty() && !s.loading && s.hasMore) vm.loadMore()
    }
    fun search() { grid.requestScrollToItem(0); vm.search(text) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(s.source?.title.orEmpty(), maxLines = 1) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = {
            IconButton(onClick = { showFilters = true }) { Icon(Icons.Default.FilterList, uiText(R.string.library_sort_filter)) }
            if (s.catalogOrders.size > 1) IconButton(onClick = { showSort = true }) {
                Icon(Icons.AutoMirrored.Filled.Sort, uiText(R.string.library_sort))
            }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(text, { text = it }, singleLine = true,
                label = { Text(uiText(R.string.action_search)) },
                trailingIcon = { IconButton(onClick = ::search) { Icon(Icons.Default.Search, uiText(R.string.action_search)) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth().padding(12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(columns = GridCells.Adaptive(110.dp), state = grid,
                    contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.catalog, key = { "${it.source.name}:${it.id}" }) { manga ->
                        CatalogCard(manga, vm) { vm.openManga(manga) }
                    }
                    if (s.loading && s.catalog.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
                if (s.catalog.isEmpty()) {
                    if (s.loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else if (s.error != null) Box(Modifier.align(Alignment.Center)) { MangaError(s.error, vm::retry, onOpenWeb) }
                    else Text(uiText(R.string.manga_empty), Modifier.align(Alignment.Center))
                } else s.error?.let { error ->
                    Box(Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.surface)) {
                        MangaError(error, vm::retry, onOpenWeb)
                    }
                }
            }
        }
    }
    if (showFilters && s.source != null) {
        CatalogFiltersDialog(s.source, vm, s.catalogPreferences, { showFilters = false }) {
            vm.setCatalogFilters(it); showFilters = false
        }
    }
    if (showSort) {
        var order by remember(s.catalogOrder) { mutableStateOf(s.catalogOrder) }
        SortFilterDialog(onDismiss = { showSort = false }, onConfirm = {
            order?.let(vm::setCatalogOrder)
            showSort = false
        }) {
            s.catalogOrders.forEach { option ->
                dev.fuyu.app.ui.settings.SettingsRadioRow(catalogSortLabel(option), order == option) { order = option }
            }
        }
    }
}

/** Adapted from Sakura's BrowseScreen.NovelCard. */
@Composable
private fun CatalogCard(n: Manga, vm: MangaViewModel, onClick: () -> Unit) {
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val display = remember(n, overrides) { vm.displayManga(n, overrides) }
    Column(Modifier.clickable(onClick = onClick)) {
        MangaCover(display, vm.coverLoader, Modifier.fillMaxWidth().aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        ItemTitle(display.title, style = MaterialTheme.typography.bodySmall, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}
