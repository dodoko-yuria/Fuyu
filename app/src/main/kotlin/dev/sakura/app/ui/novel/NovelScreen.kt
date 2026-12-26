package dev.sakura.app.ui.novel

import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.settings.SettingsRadioRow
import dev.sakura.app.ui.NovelTitle
import dev.sakura.app.ui.ToolbarSearch
import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.FileUpload
import dev.sakura.app.ui.library.rememberLocalImportPicker
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.sakura.app.ui.CoverImage
import dev.sakura.app.ui.ErrorBox
import dev.sakura.app.ui.ImageViewer
import dev.sakura.app.ui.coverModel
import dev.sakura.plugin.ChapterItem
import dev.sakura.app.ui.library.CategoryAssignDialog
import dev.sakura.plugin.NovelDetails
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelScreen(
    onBack: () -> Unit,
    onChapter: (String) -> Unit,
    onEdit: () -> Unit,
    onWeb: (String) -> Unit,
    onChallenge: () -> Unit,
    onMigrate: () -> Unit,
    vm: NovelViewModel = koinViewModel(),
    onImported: (String) -> Unit = {},
) {
    val s by vm.state.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var showSort by rememberSaveable { mutableStateOf(false) }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    val cats by vm.categoriesState.collectAsStateWithLifecycle()
    var viewer by remember { mutableStateOf<Any?>(null) }

    // Выделение глав: пути выбранных; пусто — обычный режим.
    var selected by remember { mutableStateOf(emptySet<String>()) }
    // Глава, от которой считается диапазон: зажатие второй главы выделяет всё между ней и этой.
    var anchor by remember { mutableStateOf<String?>(null) }
    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting) { selected = emptySet() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val importPicker = rememberLocalImportPicker(targetId = vm.localImportTarget, onImported = { id ->
        if (id == vm.localImportTarget) vm.refresh() else onImported(id)
    }, onError = { snackbar.showSnackbar(context.getString(R.string.import_error)) })
    LaunchedEffect(vm) {
        vm.undoActions.collectLatest { action ->
            if (snackbar.showSnackbar(action.message, actionLabel = uiText(R.string.undo_action), duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) action.undo()
        }
    }
    LaunchedEffect(Unit) { vm.downloadErrors.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.translateMessages.collect { snackbar.showSnackbar(it) } }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmLocalDelete by rememberSaveable { mutableStateOf(false) }

    // Переводчики: если их два и больше, показываем главы только выбранного перевода.
    val allChapters = s.novel?.chapters.orEmpty()
    val translators = remember(allChapters) { translatorsOf(allChapters) }
    val currentTranslator = pickTranslator(translators, s.translator)
    val fullBranch = remember(allChapters, translators, currentTranslator) { visibleChapters(allChapters, translators, currentTranslator) }
    var chapterQuery by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var readFilter by rememberSaveable { mutableStateOf(0) }
    var downloadFilter by rememberSaveable { mutableStateOf(0) }
    var bookmarkFilter by rememberSaveable { mutableStateOf(0) }
    var translateFilter by rememberSaveable { mutableStateOf(0) }
    BackHandler(enabled = searchOpen && selected.isEmpty()) { chapterQuery = ""; searchOpen = false }
    val query = chapterQuery.trim()
    val readPaths = s.read.takeIf { readFilter != 0 }
    val downloadPaths = s.downloaded.takeIf { downloadFilter != 0 }
    val bookmarkPaths = s.bookmarks.takeIf { bookmarkFilter != 0 }
    val translationPaths = s.completeTranslations.takeIf { translateFilter != 0 }
    fun matches(path: String, paths: Set<String>?, mode: Int) =
        paths == null || (mode == 1 && path in paths) || (mode == 2 && path !in paths)
    val base = remember(fullBranch, query, readFilter, downloadFilter, bookmarkFilter, translateFilter, readPaths, downloadPaths, bookmarkPaths, translationPaths) {
        if (query.isEmpty() && readPaths == null && downloadPaths == null && bookmarkPaths == null && translationPaths == null) {
            fullBranch
        } else fullBranch.filter { c ->
            c.name.contains(query, ignoreCase = true) &&
                matches(c.path, readPaths, readFilter) && matches(c.path, downloadPaths, downloadFilter) &&
                matches(c.path, bookmarkPaths, bookmarkFilter) && matches(c.path, translationPaths, translateFilter)
        }
    }
    LaunchedEffect(chapterQuery, readFilter, downloadFilter, bookmarkFilter, translateFilter, currentTranslator) { selected = emptySet(); anchor = null }
    LaunchedEffect(base) {
        if (selected.isNotEmpty()) selected = selected.intersect(base.mapTo(HashSet()) { it.path })
    }

    Scaffold(
        topBar = {
            if (selecting) SelectionTopBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onInvert = { selected = base.map { it.path }.toSet() - selected },
                onSelectAll = { selected = base.map { it.path }.toSet() },
            ) else TopAppBar(
                title = { if (searchOpen) ToolbarSearch(chapterQuery, { chapterQuery = it }, uiText(R.string.chapter_search)) else NovelTitle(s.custom?.title ?: s.novel?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { if (searchOpen) { chapterQuery = ""; searchOpen = false } else onBack() }) { if (searchOpen) Icon(Icons.Default.Close, uiText(R.string.ui_107)) else Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                actions = {
                    if (!searchOpen) IconButton(
                        onClick = {
                            val wasIn = s.inLibrary
                            if (wasIn && vm.isLocal) confirmLocalDelete = true else vm.toggleLibrary()
                            // Новую новеллу сразу предлагаем положить в категории (если они есть).
                            if (!wasIn && cats.categories.any { !it.system }) showCategories = true
                        },
                        enabled = s.novel != null && !s.deletingLocal && !importPicker.importing,
                    ) {
                        Icon(
                            if (s.inLibrary) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            if (s.inLibrary) uiText(R.string.ui_260) else uiText(R.string.ui_261),
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_171)) },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                enabled = s.novel != null && !s.refreshing,
                                onClick = { menuOpen = false; vm.refresh() },
                            )
                            if (vm.isLocal) DropdownMenuItem(
                                text = { Text(uiText(R.string.local_update_from_file)) },
                                leadingIcon = { Icon(Icons.Default.FileUpload, null) },
                                enabled = s.novel != null && s.inLibrary && !s.deletingLocal && !s.refreshing && !importPicker.importing,
                                onClick = { menuOpen = false; importPicker.open() },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_207)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null) },
                                enabled = s.novel != null && s.inLibrary,
                                onClick = { menuOpen = false; showCategories = true },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_236)) },
                                leadingIcon = { Icon(Icons.Default.Edit, null) },
                                enabled = s.novel != null,
                                onClick = { menuOpen = false; onEdit() },
                            )
                            if (s.inLibrary) DropdownMenuItem(
                                text = { Text(uiText(R.string.migration_title)) },
                                leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                                enabled = s.novel != null,
                                onClick = { menuOpen = false; onMigrate() },
                            )
                            if (!vm.isLocal) DropdownMenuItem(
                                text = { Text(uiText(R.string.ui_262)) },
                                leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                                onClick = { menuOpen = false; vm.openInBrowser(onWeb) },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.search_action)) },
                                leadingIcon = { Icon(Icons.Default.Search, null) },
                                onClick = { menuOpen = false; searchOpen = true },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.sort_filters)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                                onClick = { menuOpen = false; showSort = true },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                val bookmarkAll = selected.all { it in s.bookmarks }
                val readAll = selected.all { it in s.read }
                SelectionBottomBar(
                    bookmarkAll = bookmarkAll,
                    readAll = readAll,
                    onBookmark = { vm.toggleBookmarks(selected) },
                    onRead = { vm.setRead(selected, read = !readAll) },
                    showDownload = !vm.isLocal,
                    onDownload = { vm.downloadChapters(selected) },
                    canDelete = selected.any { it in s.downloaded || it in s.translated },
                    onDelete = { confirmDelete = true },
                    onTranslate = { vm.translateChapters(selected) },
                )
            }
        },
        snackbarHost = { dev.sakura.app.ui.SakuraSnackbarHost(snackbar) },
    ) { pad ->
        val novel = s.novel
        val err = s.error
        when {
            s.loading -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            err != null -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                ErrorBox(err, onRetry = vm::load, onChallenge = onChallenge)
            }
            novel != null -> {
                val chapters = if (s.reversed) base.asReversed() else base
                LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                    if (s.refreshing || importPicker.importing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    item { Header(novel, s, expanded, isLocal = vm.isLocal, onCover = { viewer = it }) { expanded = !expanded } }
                    s.resume?.let { r ->
                        item {
                            Button(
                                onClick = { onChapter(r.chapterPath) },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            ) {
                                Text(
                                    uiText(R.string.ui_264) + r.chapterName.ifEmpty { uiText(R.string.ui_265) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (translators.size >= 2) {
                        item {
                            Column(Modifier.padding(top = 8.dp)) {
                                Text(
                                    uiText(R.string.ui_266),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    translators.forEach { t ->
                                        FilterChip(
                                            selected = t.name == currentTranslator,
                                            onClick = { vm.setTranslator(t.name); selected = emptySet() },
                                            label = { Text("${translatorLabel(t.name)} – ${chaptersWord(t.count)}") },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            buildString {
                                append(uiText(R.string.ui_267, base.size))
                                if (s.pagesLoading) append(uiText(R.string.ui_268))
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }

                    s.warning?.let { w ->
                        item { Text(w, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
                    }
                    itemsIndexed(chapters, key = { i, c -> "$i|${c.path}" }) { i, c ->
                        ChapterRow(
                            c = c,
                            read = c.path in s.read,
                            bookmarked = c.path in s.bookmarks,
                            downloaded = c.path in s.downloaded,
                            downloading = c.path in s.downloading,
                            translated = c.path in s.completeTranslations,
                            translating = c.path in s.translating,
                            selected = c.path in selected,
                            onClick = {
                                if (selecting) {
                                    if (c.path in selected) selected = selected - c.path
                                    else { selected = selected + c.path; anchor = c.path }
                                } else onChapter(c.path)
                            },
                            onLongClick = {
                                // Выделение уже идёт и эта глава ещё не выбрана: выбираем все главы между прошлой выбранной и этой.
                                val from = anchor?.let { p -> chapters.indexOfFirst { it.path == p } } ?: -1
                                selected = if (selecting && from >= 0 && c.path !in selected) {
                                    selected + chapters.subList(minOf(from, i), maxOf(from, i) + 1).map { it.path }
                                } else selected + c.path
                                anchor = c.path
                            },
                            showDownload = !vm.isLocal,
                            onDownload = { vm.toggleDownloads(setOf(c.path)) },
                            onBookmark = { vm.toggleBookmarks(setOf(c.path)) },
                            onRead = { vm.setRead(setOf(c.path), read = c.path !in s.read) },
                        )
                    }
                }
            }
        }
    }

    if (viewer != null) ImageViewer(viewer, onClose = { viewer = null })

    if (confirmLocalDelete) {
        dev.sakura.app.ui.library.LibraryDeleteDialog(
            hasLocal = true,
            onDismiss = { confirmLocalDelete = false },
            onConfirm = { fromLibrary, downloads ->
                confirmLocalDelete = false
                if (fromLibrary) vm.deleteLocal(onBack) { message -> scope.launch { snackbar.showSnackbar(message) } }
                else if (downloads) vm.deleteDownloads(s.downloaded)
            },
        )
    }
    if (confirmDelete) {
        val preview by androidx.compose.runtime.produceState<Result<Pair<Int, Int>>?>(null, selected, s.downloaded, s.translated) {
            value = null
            value = try { Result.success(vm.deletionSpace(selected)) }
            catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) { Result.failure(error) }
        }
        val space = preview?.getOrNull()
        dev.sakura.app.ui.DataDeleteDialog(
            title = uiText(R.string.ui_213), originals = space?.first ?: 0, translations = space?.second ?: 0,
            description = if (preview == null) uiText(R.string.ui_328) else if (preview?.isFailure == true) uiText(R.string.ui_025) else null,
            enabled = space != null && !s.deletingChapters && selected.none { it in s.downloading || it in s.translating },
            onDismiss = { confirmDelete = false },
            onConfirm = { originals, translations ->
                vm.deleteChapters(selected, originals, translations)
                confirmDelete = false
                selected = emptySet()
                anchor = null
            },
        )
    }

    if (showCategories) {
        CategoryAssignDialog(
            title = s.custom?.title ?: s.novel?.name.orEmpty(),
            header = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoverImage(
                        model = coverModel(s.custom?.coverFile, s.novel?.cover, s.imageHeaders),
                        modifier = Modifier.width(72.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)),
                    )
                    Text(
                        s.custom?.title ?: s.novel?.name.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
            },
            categories = cats.categories,
            initial = vm.categoriesState.value.assign[vm.novelKey].orEmpty(),
            onSave = { ids -> vm.setCategories(ids); showCategories = false },
            onDismiss = { showCategories = false },
        )
    }

    if (showSort) {
        var reverseDraft by rememberSaveable { mutableStateOf(s.reversed) }
        var readDraft by rememberSaveable { mutableStateOf(readFilter) }
        var downloadDraft by rememberSaveable { mutableStateOf(downloadFilter) }
        var bookmarkDraft by rememberSaveable { mutableStateOf(bookmarkFilter) }
        var translateDraft by rememberSaveable { mutableStateOf(translateFilter) }
        dev.sakura.app.ui.SortFilterDialog(
            onDismiss = { showSort = false },
            onConfirm = {
                vm.setReversed(reverseDraft)
                readFilter = readDraft; downloadFilter = downloadDraft
                bookmarkFilter = bookmarkDraft; translateFilter = translateDraft
                showSort = false
            },
        ) {
            dev.sakura.app.ui.SortFilterRows(listOf(R.string.ui_275, R.string.ui_276), if (reverseDraft) 1 else 0) { reverseDraft = it == 1 }
            dev.sakura.app.ui.TriStateFilter(R.string.chapter_read, R.string.library_unread, readDraft) { readDraft = it }
            dev.sakura.app.ui.TriStateFilter(R.string.library_downloaded, R.string.chapter_not_downloaded, downloadDraft) { downloadDraft = it }
            dev.sakura.app.ui.TriStateFilter(R.string.chapter_bookmarked, R.string.chapter_not_bookmarked, bookmarkDraft) { bookmarkDraft = it }
            dev.sakura.app.ui.TriStateFilter(R.string.chapter_translated, R.string.chapter_not_translated, translateDraft) { translateDraft = it }
        }
    }
}


@Composable
private fun Header(n: NovelDetails, s: NovelState, expanded: Boolean, isLocal: Boolean, onCover: (Any?) -> Unit, onToggle: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val cover = coverModel(s.custom?.coverFile, n.cover, s.imageHeaders)
                CoverImage(
                    model = cover,
                    modifier = Modifier
                        .width(110.dp)
                        .height(165.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = cover != null) { onCover(cover) },
                )
                // Информация об источнике: иконка и название.
                if (s.sourceName.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isLocal) {
                            Icon(Icons.Default.Save, null, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(6.dp))
                        } else if (s.sourceIcon != null) {
                            AsyncImage(
                                model = s.sourceIcon,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            s.sourceName,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectionContainer {
                    NovelTitle(s.custom?.title ?: n.name, style = MaterialTheme.typography.titleLarge)
                }
                (s.custom?.author ?: n.author)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(s.custom?.status ?: n.status.name, style = MaterialTheme.typography.bodySmall)
                n.rating?.let { Text(uiText(R.string.ui_277, it), style = MaterialTheme.typography.bodySmall) }
                val genres = s.custom?.genres ?: n.genres
                if (genres.isNotEmpty()) {
                    Text(genres.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        (s.custom?.summary ?: n.summary)?.let { summary ->
            // A tap on the parent expands the description; the child owns long-press selection.
            Box(Modifier.clickable(onClick = onToggle)) {
                SelectionContainer {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    c: ChapterItem,
    read: Boolean,
    bookmarked: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showDownload: Boolean,
    onDownload: () -> Unit,
    onBookmark: () -> Unit,
    onRead: () -> Unit,
    downloaded: Boolean,
    downloading: Boolean,
    translated: Boolean,
    translating: Boolean,
) {
    // Прочитанные главы приглушены, как в LNReader.
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (read) 0.5f else 1f)
    val time = c.releaseTime
    // Кнопки видны всегда. Нажатая (скачано, в закладках, прочитано) закрашена цветом акцента, ненажатая приглушена.
    val accent = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) accent.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Значок перед названием: глава переведена (или переводится сейчас).
                if (translating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else if (translated) Icon(Icons.Default.Translate, uiText(R.string.ui_278), Modifier.size(18.dp), tint = accent)
                if (translating || translated) Spacer(Modifier.width(8.dp))
                Text(c.name, color = color, style = MaterialTheme.typography.bodyLarge)
            }
            if (time != null) Text(time, color = color, style = MaterialTheme.typography.bodySmall)
        }
        if (showDownload) IconButton(onClick = onDownload, enabled = !downloading) {
            if (downloading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Download, if (downloaded) uiText(R.string.ui_188) else uiText(R.string.ui_212), tint = if (downloaded) accent else idle)
        }
        IconButton(onClick = onBookmark) {
            Icon(
                if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                uiText(R.string.ui_279),
                tint = if (bookmarked) accent else idle,
            )
        }
        IconButton(onClick = onRead) {
            Icon(
                if (read) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                uiText(R.string.ui_280),
                tint = if (read) accent else idle,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(count: Int, onClose: () -> Unit, onInvert: () -> Unit, onSelectAll: () -> Unit) {
    TopAppBar(
        title = { Text(count.toString()) },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, uiText(R.string.ui_281)) } },
        actions = {
            IconButton(onClick = onInvert) { Icon(Icons.Default.SwapHoriz, uiText(R.string.ui_282)) }
            IconButton(onClick = onSelectAll) { Icon(Icons.Default.SelectAll, uiText(R.string.ui_204)) }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    )
}

/** Local books are already offline; translation and deletion actions remain available. */
@Composable
private fun SelectionBottomBar(
    bookmarkAll: Boolean,
    readAll: Boolean,
    onBookmark: () -> Unit,
    onRead: () -> Unit,
    showDownload: Boolean,
    onDownload: () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
    onTranslate: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = onBookmark) {
            Icon(if (bookmarkAll) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd, uiText(R.string.ui_283))
        }
        IconButton(onClick = onRead) {
            Icon(if (readAll) Icons.Default.RemoveDone else Icons.Default.DoneAll, uiText(R.string.ui_284))
        }
        if (showDownload) IconButton(onClick = onDownload) { Icon(Icons.Default.Download, uiText(R.string.ui_212)) }
        IconButton(onClick = onTranslate) { Icon(Icons.Default.Translate, uiText(R.string.ui_285)) }
        IconButton(onClick = onDelete, enabled = canDelete) { Icon(Icons.Default.Delete, uiText(R.string.ui_286)) }
    }
}


