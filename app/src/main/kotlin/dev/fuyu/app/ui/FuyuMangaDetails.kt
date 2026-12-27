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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import org.jsoup.Jsoup
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun FuyuMangaDetails(s: MangaState, vm: MangaViewModel, onBack: () -> Unit, onOpenWeb: (String) -> Unit) {
    val raw = s.manga ?: return
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val manga = remember(raw, overrides) { vm.displayManga(raw, overrides) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val entries by vm.entries.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val entry = entries.find { it.source == manga.source.name && it.id == manga.id }
    val favorite = entry?.favorite == true
    val read = entry?.completedChapters.orEmpty()
    val marked = bookmarks.filter { it.entry.source == manga.source.name && it.entry.id == manga.id }.mapTo(hashSetOf()) { it.chapterId }
    val all = manga.chapters.orEmpty().distinctBy { it.id }
    val branches = all.map { it.branch }.distinct()
    var branch by rememberSaveable(manga.id) { mutableStateOf<String?>(null) }
    val activeBranch = if (branch in branches) branch else branches.firstOrNull()
    var expanded by rememberSaveable(manga.id) { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var reverse by rememberSaveable { mutableStateOf(true) }
    var readFilter by rememberSaveable { mutableIntStateOf(0) }
    var bookmarkFilter by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    var assign by remember { mutableStateOf(false) }
    var cover by remember { mutableStateOf(false) }
    var removeDownload by remember { mutableStateOf<String?>(null) }
    var selected by remember(manga.id) { mutableStateOf(emptySet<Long>()) }
    var anchor by remember { mutableStateOf<Long?>(null) }
    val selecting = selected.isNotEmpty()
    val chapters = remember(all, activeBranch, query, reverse, read, marked, readFilter, bookmarkFilter) {
        all.filter { c ->
            (branches.size < 2 || c.branch == activeBranch) && chapterLabel(c).contains(query.trim(), true) &&
                (readFilter == 0 || (c.id in read) == (readFilter == 1)) &&
                (bookmarkFilter == 0 || (c.id in marked) == (bookmarkFilter == 1))
        }.let { if (reverse) it.asReversed() else it }
    }
    BackHandler(enabled = selecting || searchOpen) {
        if (selecting) { selected = emptySet(); anchor = null } else { searchOpen = false; query = "" }
    }
    LaunchedEffect(chapters) { selected = selected.intersect(chapters.mapTo(hashSetOf()) { it.id }) }
    Scaffold(
        snackbarHost = { FuyuSnackbarHost(snackbar) },
        topBar = {
            if (selecting) TopAppBar(
                title = { Text(selected.size.toString()) },
                navigationIcon = { IconButton(onClick = { selected = emptySet(); anchor = null }) { Icon(Icons.Default.Close, uiText(R.string.ui_107)) } },
                actions = {
                    IconButton(onClick = { selected = chapters.mapTo(hashSetOf()) { it.id } }) { Icon(Icons.Default.SelectAll, uiText(R.string.ui_204)) }
                }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) else TopAppBar(
                title = { if (searchOpen) ToolbarSearch(query, { query = it }, uiText(R.string.fuyu_chapter_search))
                    else ItemTitle(manga.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { if (searchOpen) { searchOpen = false; query = "" } else onBack() }) {
                    Icon(if (searchOpen) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back))
                } },
                actions = {
                    if (!searchOpen) {
                        IconButton(onClick = { vm.toggleFavorite(raw); if (!favorite) assign = true }) {
                            Icon(if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                uiText(if (favorite) R.string.favorite_remove else R.string.favorite_add))
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(uiText(R.string.ui_171)) }, leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                    enabled = !s.loading, onClick = { menu = false; vm.refreshDetails() })
                                DropdownMenuItem(text = { Text(uiText(R.string.edit_manga)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    enabled = !s.loading && s.error == null, onClick = { menu = false; vm.openEditor() })
                                if (favorite) DropdownMenuItem(text = { Text(uiText(R.string.migration_title)) },
                                    leadingIcon = { Icon(Icons.Default.SwapHoriz, null) }, enabled = !s.loading && s.error == null,
                                    onClick = { menu = false; vm.openMigration() })
                                if (favorite) DropdownMenuItem(text = { Text(uiText(R.string.library_categories)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                    onClick = { menu = false; assign = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.action_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                                    onClick = { menu = false; searchOpen = true })
                                DropdownMenuItem(text = { Text(uiText(R.string.library_sort_filter)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                                    onClick = { menu = false; filters = true })
                                if (manga.publicUrl.startsWith("https://") || manga.publicUrl.startsWith("http://")) DropdownMenuItem(
                                    text = { Text(uiText(R.string.manga_open_site)) }, leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                                    onClick = { menu = false; onOpenWeb(manga.publicUrl) })
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) Surface(color = MaterialTheme.colorScheme.background) {
                val allRead = selected.all { it in read }
                val allMarked = selected.all { it in marked }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = {
                        all.filter { it.id in selected && ((it.id in marked) == allMarked) }.forEach { vm.toggleBookmark(raw, it) }
                        selected = emptySet(); anchor = null
                    }) { Icon(if (allMarked) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd, uiText(R.string.fuyu_bookmarks)) }
                    IconButton(onClick = { vm.downloadChapters(raw, all.filter { it.id in selected }); selected = emptySet(); anchor = null }) {
                        Icon(Icons.Default.Download, uiText(R.string.library_download_title))
                    }
                    IconButton(onClick = { vm.setChaptersRead(raw, selected, !allRead); selected = emptySet(); anchor = null }) {
                        Icon(if (allRead) Icons.Default.RemoveDone else Icons.Default.DoneAll, uiText(if (allRead) R.string.ui_211 else R.string.ui_210))
                    }
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            if (s.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            s.error?.let { error -> item { MangaError(error, vm::retry, onOpenWeb) } }
            item { MangaHeader(manga, vm, expanded, { expanded = !expanded }, { cover = true }) }
            if (all.isNotEmpty()) item {
                val last = vm.position(manga)
                val chapter = all.find { it.id == last?.chapterId }
                FuyuTonalButton(onClick = { vm.resume(manga) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), enabled = !s.loading) {
                    Text(if (chapter != null) uiText(R.string.manga_resume) + " · " + chapterLabel(chapter) else uiText(R.string.manga_read),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (branches.size > 1) item {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(uiText(R.string.fuyu_branches), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        branches.forEach { b ->
                            FilterChip(selected = b == activeBranch, onClick = { branch = b; selected = emptySet() },
                                label = { Text(b ?: uiText(R.string.fuyu_default_branch)) })
                        }
                    }
                }
            }
            item {
                Text(uiText(R.string.fuyu_chapters_count, chapters.size), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
            }
            if (!s.loading && chapters.isEmpty()) item { Text(uiText(R.string.manga_no_chapters), Modifier.padding(16.dp)) }
            itemsIndexed(chapters, key = { _, c -> c.id }) { index, chapter ->
                val downloadKey = mangaKey(manga.source.name, manga.id, chapter.id)
                val isDownloaded = downloads.any { it.key == downloadKey }
                val task = tasks[downloadKey]
                ChapterRow(chapter, chapter.id in read, chapter.id in marked, chapter.id in selected,
                    downloaded = isDownloaded, downloading = task != null,
                    onDownload = {
                        when {
                            task != null -> vm.cancelDownload(downloadKey)
                            isDownloaded -> removeDownload = downloadKey
                            else -> vm.downloadChapters(raw, listOf(chapter))
                        }
                    },
                    onClick = {
                        if (selecting) selected = if (chapter.id in selected) selected - chapter.id else selected + chapter.id
                        else vm.openChapter(chapter)
                    }, onLongClick = {
                        val from = anchor?.let { id -> chapters.indexOfFirst { it.id == id } } ?: -1
                        selected = if (selecting && from >= 0 && chapter.id !in selected)
                            selected + chapters.subList(minOf(from, index), maxOf(from, index) + 1).map { it.id }
                        else selected + chapter.id
                        anchor = chapter.id
                    }, onBookmark = { vm.toggleBookmark(raw, chapter) },
                    onRead = { vm.setChaptersRead(raw, setOf(chapter.id), chapter.id !in read) })
            }
        }
    }
    removeDownload?.let { key ->
        FuyuAlertDialog(onDismissRequest = { removeDownload = null }, title = { Text(uiText(R.string.fuyu_remove_download)) },
            confirmButton = { TextButton(onClick = { vm.removeDownload(key); removeDownload = null }) { Text(uiText(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { removeDownload = null }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (assign) CategoryAssignDialog(mangaKey(manga.source.name, manga.id), vm) { assign = false }
    if (filters) SortFilterDialog(onDismiss = { filters = false }, onConfirm = { filters = false }) {
        SortFilterRows(listOf(R.string.history_newest, R.string.history_oldest), if (reverse) 0 else 1) { reverse = it == 0 }
        TriStateFilter(R.string.filter_finished, R.string.filter_unread, readFilter) { readFilter = it }
        TriStateFilter(R.string.fuyu_bookmarks, R.string.fuyu_not_bookmarked, bookmarkFilter) { bookmarkFilter = it }
    }
    if (cover) FuyuDialog(onDismissRequest = { cover = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false), systemBarBackground = Color.Black) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            MangaCover(manga, vm.coverLoader, Modifier.fillMaxSize(), large = true, scale = ContentScale.Fit)
            IconButton(onClick = { cover = false }, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()) {
                Icon(Icons.Default.Close, uiText(R.string.action_close), tint = Color.White)
            }
        }
    }
}

@Composable
private fun MangaHeader(n: Manga, vm: MangaViewModel, expanded: Boolean, onToggle: () -> Unit, onCover: () -> Unit) {
    val description = remember(n.description) { Jsoup.parse(n.description.orEmpty()).text() }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MangaCover(n, vm.coverLoader, Modifier.width(110.dp).height(165.dp)
                    .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onCover), large = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SourceIcon(n.source.name)
                    Spacer(Modifier.width(6.dp))
                    Text(n.source.name, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    Row(Modifier.fillMaxWidth().background(if (selected) accent.copy(alpha = 0.12f) else Color.Transparent)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(chapterLabel(c), color = color, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(c.scanlator?.takeIf { it.isNotBlank() }, c.uploadDate.takeIf { it > 0 }?.let {
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))
            }).joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, color = color, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = onDownload) {
            Icon(if (downloading) Icons.Default.Close else if (downloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                uiText(R.string.library_download_title), tint = if (downloaded) accent else idle)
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
