// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fuyu.app.UiLanguage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import org.jsoup.Jsoup
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun FuyuMangaDetails(s: MangaState, vm: MangaViewModel, onBack: () -> Unit, onOpenWeb: (String) -> Unit, listState: LazyListState) {
    val raw = s.manga ?: return
    if (s.loading || raw.chapters == null) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(raw.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } })
        }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (s.loading || s.error == null) CircularProgressIndicator()
                else s.error?.let { error ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MangaError(error, vm::retry, onOpenWeb, { vm.enableSource(it) })
                        if (raw.publicUrl.startsWith("https://") || raw.publicUrl.startsWith("http://"))
                            TextButton(onClick = { onOpenWeb(raw.publicUrl) }) { Text(uiText(R.string.manga_open_site)) }
                    }
                }
            }
        }
        return
    }
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val manga = remember(raw, overrides) { vm.displayManga(raw, overrides) }
    val context = LocalContext.current
    val shortcutScope = rememberCoroutineScope()
    val recommendationOptions by vm.recommendationOptions.collectAsStateWithLifecycle()
    val related by produceState<List<Manga>>(emptyList(), raw.source.name, raw.id, recommendationOptions) {
        value = emptyList()
        value = emptyList()
        try { value = vm.relatedManga(raw, recommendationOptions) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { value = emptyList() }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val entries by vm.entries.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val entry = entries.find { it.source == manga.source.name && it.id == manga.id }
    val favorite = entry?.favorite == true
    val read = entry?.completedChapters.orEmpty()
    val marked = bookmarks.filter { it.entry.source == manga.source.name && it.entry.id == manga.id }.mapTo(hashSetOf()) { it.chapterId }
    val all = manga.chapters.orEmpty().distinctBy { it.id }
    val initial = remember(manga.source.name, manga.id) { vm.titlePreferences(manga) }
    var options by remember(manga.source.name, manga.id) { mutableStateOf(initial) }
    fun updateOptions(value: TitlePreferences) {
        options = value
        // Reader preferences may have changed since this screen was opened.
        val current = vm.titlePreferences(raw)
        vm.saveTitlePreferences(raw, value.copy(readerMode = current.readerMode, crop = current.crop, display = current.display))
    }
    val branches = all.map(::chapterBranch).distinct()
    val activeBranch = options.branch?.takeIf { it in branches } ?: branches.firstOrNull().orEmpty()
    val inBranch = all.filter { chapterBranch(it) == activeBranch }
    val translators = translatorCounts(inBranch)
    val activeTranslator = options.translator?.takeIf { value -> translators.any { it.first == value } }
        ?: translators.firstOrNull()?.first.orEmpty()
    val resume = resumeChapter(all, vm.position(raw), activeBranch, activeTranslator, translators.size > 1)
    val downloadedIds = downloads.filter { it.entry.key == mangaKey(manga.source.name, manga.id) }.mapTo(hashSetOf()) { it.chapterId }
    var expanded by rememberSaveable(manga.source.name, manga.id) { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    var assign by remember { mutableStateOf(false) }
    var cover by remember { mutableStateOf(false) }
    var chooseCover by remember { mutableStateOf(false) }
    var removeDownload by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selected by remember(manga.source.name, manga.id) { mutableStateOf(emptySet<Long>()) }
    var anchor by remember { mutableStateOf<Long?>(null) }
    val selecting = selected.isNotEmpty()
    fun matches(id: Long, values: Set<Long>, mode: Int) = mode == 0 || (id in values) == (mode == 1)
    val chapters = inBranch.filter { c ->
        (translators.size < 2 || chapterTranslator(c) == activeTranslator) &&
            chapterLabel(c).contains(query.trim(), true) && matches(c.id, read, options.read) &&
            matches(c.id, marked, options.bookmarked) && matches(c.id, downloadedIds, options.downloaded)
    }.let { if (options.reverse) it.asReversed() else it }
    val gridSpan = chapterGridSpan(LocalConfiguration.current.screenWidthDp, LocalDensity.current.fontScale)
    var gridAnchor by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    fun captureGridAnchor() {
        gridAnchor = listState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { item ->
            val key = item.key as? String ?: return@firstNotNullOfOrNull null
            val id = key.removePrefix("chapter:").removePrefix("grid:").toLongOrNull()
            if (id != null && (key.startsWith("chapter:") || key.startsWith("grid:"))) id to item.offset else null
        }
    }
    val chapterStart = 2 + (if (resume != null) 1 else 0) +
        (if (branches.size > 1) 1 else 0) + (if (translators.size > 1) 1 else 0)
    // Capture the old layout before the refreshed model is measured.
    val visibleChapter = remember(raw, resume?.id) {
        listState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { item ->
            val id = (item.key as? String)?.removePrefix("chapter:")?.toLongOrNull()
            if (id != null && (item.key as String).startsWith("chapter:")) id to item.offset else null
        }
    }
    val lastFilter = remember(manga.source.name, manga.id) { arrayOf<Any?>(options, query, activeBranch, activeTranslator) }
    LaunchedEffect(raw, resume?.id) {
        val filter = arrayOf<Any?>(options, query, activeBranch, activeTranslator)
        if (lastFilter.contentEquals(filter) && visibleChapter != null) {
            val index = chapters.indexOfFirst { it.id == visibleChapter.first }
            if (index >= 0) listState.scrollToItem(chapterStart + index, -visibleChapter.second)
        }
        for (i in filter.indices) lastFilter[i] = filter[i]
    }
    SideEffect {
        lastFilter[0] = options
        lastFilter[1] = query
        lastFilter[2] = activeBranch
        lastFilter[3] = activeTranslator
    }
    BackHandler(enabled = selecting || searchOpen) {
        if (selecting) { selected = emptySet(); anchor = null } else { searchOpen = false; query = "" }
    }
    LaunchedEffect(options.chapterGrid, gridSpan) {
        val saved = gridAnchor ?: return@LaunchedEffect
        val index = chapters.indexOfFirst { it.id == saved.first }
        if (index >= 0) listState.scrollToItem(chapterStart + if (options.chapterGrid) index / gridSpan else index, -saved.second)
        gridAnchor = null
    }
    LaunchedEffect(query, options.reverse, options.read, options.downloaded, options.bookmarked, activeBranch, activeTranslator) {
        selected = emptySet(); anchor = null
    }
    LaunchedEffect(chapters) { selected = selected.intersect(chapters.mapTo(hashSetOf()) { it.id }) }
    Scaffold(
        snackbarHost = { FuyuSnackbarHost(snackbar) },
        topBar = {
            if (selecting) TopAppBar(
                title = { Text(selected.size.toString()) },
                navigationIcon = { IconButton(onClick = { selected = emptySet(); anchor = null }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                actions = {
                    IconButton(onClick = { selected = chapters.mapTo(hashSetOf()) { it.id } - selected }) {
                        Icon(Icons.Default.SwapHoriz, uiText(R.string.title_invert))
                    }
                    IconButton(onClick = { selected = chapters.mapTo(hashSetOf()) { it.id } }) { Icon(Icons.Default.SelectAll, uiText(R.string.ui_204)) }
                }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) else TopAppBar(
                title = { if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.fuyu_chapter_search))
                    else ItemTitle(manga.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(modifier = Modifier.testTag("details-back"), onClick = { if (searchOpen) { searchOpen = false; query = "" } else onBack() }) {
                    Icon(if (searchOpen) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back))
                } },
                actions = {
                    if (!searchOpen) {
                        IconButton(onClick = { vm.toggleFavorite(raw); if (!favorite && categories.categories.any { !it.system }) assign = true }) {
                            Icon(if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                uiText(if (favorite) R.string.favorite_remove else R.string.favorite_add))
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                            FuyuDropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.pin_shortcut)) }, leadingIcon = { Icon(Icons.Default.AddToHomeScreen, null) },
                                    onClick = {
                                        menu = false
                                        shortcutScope.launch { shortcutFeedback(context, vm.pinManga(manga)) }
                                    })
                                DropdownMenuItem(text = { Text(uiText(R.string.ui_171)) }, leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                    enabled = !s.loading && !s.checkingDetails, onClick = { menu = false; vm.refreshDetails() })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_categories)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                    enabled = favorite, onClick = { menu = false; assign = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.cover_choices)) }, leadingIcon = { Icon(Icons.Default.Image, null) },
                                    onClick = { menu = false; chooseCover = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.edit_manga)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    enabled = !s.loading && s.error == null, onClick = { menu = false; vm.openEditor() })
                                DropdownMenuItem(text = { Text(uiText(R.string.kt_find_alternatives)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                                    onClick = { menu = false; vm.openAlternatives() })
                                if (favorite) DropdownMenuItem(text = { Text(uiText(R.string.migration_title)) },
                                    leadingIcon = { Icon(Icons.Default.SwapHoriz, null) }, enabled = !s.loading && s.error == null,
                                    onClick = { menu = false; vm.openMigration() })
                                if (manga.publicUrl.startsWith("https://") || manga.publicUrl.startsWith("http://")) DropdownMenuItem(
                                    text = { Text(uiText(R.string.manga_open_site)) }, leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                                    onClick = { menu = false; onOpenWeb(manga.publicUrl) })
                                DropdownMenuItem(text = { Text(uiText(R.string.action_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                                    onClick = { menu = false; searchOpen = true })
                                val branchChapters = selectedTranslationBranch(all, activeBranch, activeTranslator, translators.size > 1)
                                    .filterNot { it.id in downloadedIds || mangaKey(manga.source.name, manga.id, it.id) in tasks }
                                val branchName = activeBranch.ifBlank { uiText(R.string.title_default_branch) } +
                                    if (translators.size > 1) " · " + activeTranslator.ifBlank { uiText(R.string.title_unknown_translator) } else ""
                                DropdownMenuItem(text = {
                                    Column {
                                        Text(uiText(R.string.download_branch))
                                        Text("$branchName · ${branchChapters.size}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }, leadingIcon = { Icon(Icons.Default.Download, null) }, enabled = branchChapters.isNotEmpty(),
                                    onClick = { menu = false; vm.downloadChapters(raw, branchChapters) })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                                    onClick = { menu = false; filters = true })
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                val allRead = selected.all { it in read }
                val allMarked = selected.all { it in marked }
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                    .navigationBarsPadding().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = {
                        all.filter { it.id in selected && ((it.id in marked) == allMarked) }.forEach { vm.toggleBookmark(raw, it) }
                        selected = emptySet(); anchor = null
                    }) { Icon(if (allMarked) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd, uiText(R.string.fuyu_bookmarks)) }
                    IconButton(onClick = { vm.setChaptersRead(raw, selected, !allRead); selected = emptySet(); anchor = null }) {
                        Icon(if (allRead) Icons.Default.RemoveDone else Icons.Default.DoneAll, uiText(if (allRead) R.string.ui_211 else R.string.ui_210))
                    }
                    IconButton(onClick = { vm.downloadChapters(raw, all.filter { it.id in selected }); selected = emptySet(); anchor = null }) {
                        Icon(Icons.Default.Download, uiText(R.string.library_download_title))
                    }
                    IconButton(enabled = selected.any { it in downloadedIds }, onClick = {
                        removeDownload = selected.filter { it in downloadedIds }.mapTo(hashSetOf()) { mangaKey(manga.source.name, manga.id, it) }
                    }) { Icon(Icons.Default.Delete, uiText(R.string.title_remove_downloads)) }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            item(key = "header") { MangaHeader(manga, vm, expanded, { expanded = !expanded }, { cover = true }) }
            resume?.let { chapter ->
                item(key = "resume") {
                    Button(onClick = { vm.openChapter(chapter) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Text(uiText(R.string.title_continue, chapterLabel(chapter)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (branches.size > 1) item(key = "branches") {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(uiText(R.string.title_branch), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        branches.forEach { b ->
                            FilterChip(selected = b == activeBranch, onClick = {
                                updateOptions(options.copy(branch = b, translator = null)); selected = emptySet(); anchor = null
                            }, label = { Text(b.ifBlank { uiText(R.string.title_default_branch) }) })
                        }
                    }
                }
            }
            if (translators.size > 1) item(key = "translators") {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(uiText(R.string.title_translator), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        translators.forEach { (name, count) ->
                            FilterChip(selected = name == activeTranslator, onClick = {
                                updateOptions(options.copy(branch = activeBranch, translator = name)); selected = emptySet(); anchor = null
                            }, label = { Text("${name.ifBlank { uiText(R.string.title_unknown_translator) }} – ${UiLanguage.quantity(R.plurals.chapter_count, count, count)}") })
                        }
                    }
                }
            }
            item(key = "count") {
                Text(uiText(R.string.fuyu_chapters_count, chapters.size), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
            }
            if (chapters.isEmpty()) item(key = "empty") {
                Text(uiText(if (all.isEmpty()) R.string.manga_no_chapters else R.string.manga_empty), Modifier.padding(16.dp))
            }
            @Composable
            fun ChapterEntry(index: Int, chapter: MangaChapter, grid: Boolean) {
                val downloadKey = mangaKey(manga.source.name, manga.id, chapter.id)
                val isDownloaded = chapter.id in downloadedIds
                val task = tasks[downloadKey]
                val open = {
                    if (selecting) {
                        if (chapter.id in selected) selected = selected - chapter.id
                        else { selected = selected + chapter.id; anchor = chapter.id }
                    } else vm.openChapter(chapter)
                }
                val long = {
                    val from = anchor?.let { id -> chapters.indexOfFirst { it.id == id } } ?: -1
                    selected = if (selecting && from >= 0 && chapter.id !in selected)
                        selected + chapters.subList(minOf(from, index), maxOf(from, index) + 1).map { it.id }
                    else selected + chapter.id
                    anchor = chapter.id
                }
                val download = {
                    when {
                        task != null -> Unit
                        isDownloaded -> removeDownload = setOf(downloadKey)
                        else -> vm.downloadChapters(raw, listOf(chapter))
                    }
                }
                if (grid) {
                    ChapterGridTile(chapter, chapter.id in read, chapter.id in marked, chapter.id in selected,
                        isDownloaded, task != null, chapter.id == resume?.id, open, long, download)
                } else {
                    ChapterRow(chapter, chapter.id in read, chapter.id in marked, chapter.id in selected,
                        downloaded = isDownloaded, downloading = task != null, onDownload = download,
                        onClick = open, onLongClick = long, onBookmark = { vm.toggleBookmark(raw, chapter) },
                        onRead = { vm.setChaptersRead(raw, setOf(chapter.id), chapter.id !in read) })
                }
            }
            if (options.chapterGrid) {
                val rows = chapters.chunked(gridSpan)
                items(rows.size, key = { "grid:${rows[it].first().id}" }) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows[row].forEachIndexed { column, chapter ->
                            Box(Modifier.weight(1f)) { ChapterEntry(row * gridSpan + column, chapter, true) }
                        }
                        repeat(gridSpan - rows[row].size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else {
                itemsIndexed(chapters, key = { _, c -> "chapter:${c.id}" }) { index, chapter ->
                    ChapterEntry(index, chapter, false)
                }
            }
            if (related.isNotEmpty()) item(key = "related") {
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FeedHeader(uiText(R.string.related_manga))
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(related, key = { mangaKey(it.source.name, it.id) }) { other ->
                            Column(Modifier.width(110.dp).clickable { vm.openRelated(other) }) {
                                MangaCover(other, vm.coverLoader, Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(8.dp)))
                                ItemTitle(other.title, Modifier.padding(top = 4.dp), MaterialTheme.typography.bodySmall, 2, TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (s.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
    if (removeDownload.isNotEmpty()) {
        FuyuAlertDialog(onDismissRequest = { removeDownload = emptySet() }, title = { Text(uiText(R.string.title_remove_downloads)) },
            text = { Text(removeDownload.size.toString()) },
            confirmButton = { TextButton(onClick = {
                removeDownload.forEach(vm::removeDownload); removeDownload = emptySet(); selected = emptySet(); anchor = null
            }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removeDownload = emptySet() }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (assign) CategoryAssignDialog(mangaKey(manga.source.name, manga.id), vm) { assign = false }
    if (filters) {
        var draft by remember { mutableStateOf(options) }
        SortFilterDialog(onDismiss = { filters = false }, onConfirm = {
            if (draft.chapterGrid != options.chapterGrid) captureGridAnchor()
            updateOptions(draft); filters = false
            if (draft.copy(chapterGrid = options.chapterGrid) != options) { selected = emptySet(); anchor = null }
        }) {
            SortFilterRows(listOf(R.string.chapters_list, R.string.chapters_grid), if (draft.chapterGrid) 1 else 0) {
                draft = draft.copy(chapterGrid = it == 1)
            }
            SortFilterRows(listOf(R.string.history_newest, R.string.history_oldest), if (draft.reverse) 0 else 1) { draft = draft.copy(reverse = it == 0) }
            TriStateFilter(R.string.title_read_filter, R.string.title_unread_filter, draft.read) { draft = draft.copy(read = it) }
            TriStateFilter(R.string.title_downloaded_filter, R.string.title_not_downloaded_filter, draft.downloaded) { draft = draft.copy(downloaded = it) }
            TriStateFilter(R.string.fuyu_bookmarks, R.string.fuyu_not_bookmarked, draft.bookmarked) { draft = draft.copy(bookmarked = it) }
        }
    }
    if (chooseCover) AlternativeCovers(raw, manga, vm) { chooseCover = false }
    if (cover) {
        val context = LocalContext.current
        val request = remember(context, manga) { mangaCoverRequest(context, manga, large = true) }
        MangaImageViewer(request, vm.coverLoader) { cover = false }
    }
}

@Composable
private fun MangaHeader(n: Manga, vm: MangaViewModel, expanded: Boolean, onToggle: () -> Unit, onCover: () -> Unit) {
    val description = remember(n.description) { Jsoup.parse(n.description.orEmpty()).text() }
    Column(Modifier.fillMaxWidth().testTag("details-header").padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MangaCover(n, vm.coverLoader, Modifier.width(110.dp).height(165.dp)
                    .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = !n.coverUrl.isNullOrBlank() || !n.largeCoverUrl.isNullOrBlank(), onClick = onCover), large = true)
                val source = remember(n.source.name) {
                    n.source as? ParserMangaSource ?: vm.sources.find { it.name == n.source.name }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SourceIcon(source, vm, Modifier.size(24.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(source?.title ?: n.source.name, modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectionContainer { ItemTitle(n.title, style = MaterialTheme.typography.titleLarge) }
                if (n.authors.isNotEmpty()) Text(n.authors.joinToString(), style = MaterialTheme.typography.bodyMedium)
                n.state?.let { Text(uiText(mangaStatusLabel(it.name)), style = MaterialTheme.typography.bodySmall) }
                if (n.rating > 0) Text("${(n.rating * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                if (n.tags.isNotEmpty()) Text(n.tags.joinToString(" · ") { it.title }, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (description.isNotBlank()) Box(Modifier.clickable(onClick = onToggle)) {
            SelectionContainer { Text(description, style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(c: MangaChapter, read: Boolean, bookmarked: Boolean, selected: Boolean,
    downloaded: Boolean, downloading: Boolean, onDownload: () -> Unit,
    onClick: () -> Unit, onLongClick: () -> Unit, onBookmark: () -> Unit, onRead: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurfaceVariant
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (read) 0.5f else 1f)
    Row(Modifier.fillMaxWidth().testTag("chapter-${c.id}").background(if (selected) accent.copy(alpha = 0.12f) else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(chapterLabel(c), color = color, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(c.scanlator?.takeIf { it.isNotBlank() }, c.uploadDate.takeIf { it > 0 }?.let {
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))
            }).joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, color = color, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = onDownload, enabled = !downloading) {
            if (downloading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Download, uiText(if (downloaded) R.string.title_downloaded_filter else R.string.library_download_title),
                tint = if (downloaded) accent else idle)
        }
        IconButton(onClick = onBookmark) {
            Icon(if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, uiText(R.string.fuyu_bookmarks),
                tint = if (bookmarked) accent else idle)
        }
        IconButton(onClick = onRead) {
            Icon(if (read) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline, uiText(R.string.ui_210),
                tint = if (read) accent else idle)
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterGridTile(chapter: MangaChapter, read: Boolean, bookmarked: Boolean, selected: Boolean,
    downloaded: Boolean, downloading: Boolean, current: Boolean, onClick: () -> Unit, onLongClick: () -> Unit,
    onDownload: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("chapter-${chapter.id}")
        .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp), color = if (selected) colors.primaryContainer else colors.surfaceContainer) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(chapterLabel(chapter), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (!chapter.scanlator.isNullOrBlank()) Text(chapter.scanlator.orEmpty(), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (read) Icon(Icons.Default.CheckCircle, uiText(R.string.ui_210), Modifier.size(16.dp), tint = colors.primary)
                if (bookmarked) Icon(Icons.Default.Bookmark, uiText(R.string.fuyu_bookmarks), Modifier.size(16.dp), tint = colors.primary)
                if (current) Icon(Icons.Default.PlayArrow, uiText(R.string.port_active), Modifier.size(16.dp), tint = colors.primary)
                Spacer(Modifier.weight(1f))
                if (downloading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else IconButton(onClick = onDownload, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Download, uiText(R.string.library_download_title), Modifier.size(18.dp),
                        tint = if (downloaded) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}
