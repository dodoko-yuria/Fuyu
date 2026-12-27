// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.Slider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged

private data class ReaderSeek(val index: Int, val revision: Int)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun MangaReaderScreen(
    state: MangaState,
    vm: MangaViewModel,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val session = state.session ?: return
    var controls by rememberSaveable { mutableStateOf(true) }
    var sheet by remember { mutableStateOf("") }
    var seek by remember(session) { mutableStateOf<ReaderSeek?>(null) }
    var drag by remember(session) { mutableStateOf<Float?>(null) }
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val displayTitle = overrides[mangaKey(session.manga.source.name, session.manga.id)]?.title ?: session.manga.title
    val marks by vm.bookmarks.collectAsStateWithLifecycle()
    val bookmarked = marks.any { it.entry.source == session.manga.source.name && it.entry.id == session.manga.id && it.chapterId == session.chapter.id }
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val activity = remember(context) {
        var c: android.content.Context = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        c as? android.app.Activity
    }
    DisposableEffect(activity, view, controls) {
        val controller = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, view) }
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (controls) controller?.show(bars) else {
            controller?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(bars)
        }
        onDispose { controller?.show(bars) }
    }
    DisposableEffect(session) { onDispose { session.setVisible(emptyList()) } }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black)) {
        key(session.chapter.id, state.mode) {
            val initial = remember { state.pageIndex.coerceIn(session.pages.indices) }
            if (state.mode == MangaReaderMode.WEBTOON) {
                WebtoonReader(session, initial, state.crop, vm::selectPage, vm::completeChapter, { controls = !controls }, onOpenWeb, seek)
            } else {
                PagedReader(session, initial, state.mode, state.crop, vm::selectPage, { controls = !controls }, onOpenWeb, seek)
            }
        }
        if (controls) {
            androidx.compose.material3.TopAppBar(
                title = {
                    Column {
                        Text(chapterLabel(session.chapter), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(displayTitle, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                modifier = Modifier.align(Alignment.TopCenter),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.manga_back)) } },
                actions = { IconButton(onClick = { sheet = "settings" }) {
                    Icon(Icons.Default.MoreVert, uiText(R.string.manga_reader_settings))
                } },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .then(Modifier.navigationBarsPadding()).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val previous = vm.adjacentChapter(-1)
                val next = vm.adjacentChapter(1)
                IconButton(onClick = { previous?.let(vm::openChapter) }, enabled = previous != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiText(R.string.manga_previous_chapter))
                }
                Slider(value = drag ?: state.pageIndex.toFloat(),
                    onValueChange = { drag = it },
                    onValueChangeFinished = {
                        drag?.let { seek = ReaderSeek(it.toInt().coerceIn(session.pages.indices), (seek?.revision ?: 0) + 1) }
                        drag = null
                    }, valueRange = 0f..session.pages.lastIndex.coerceAtLeast(1).toFloat(),
                    enabled = session.pages.size > 1, modifier = Modifier.weight(1f))
                IconButton(onClick = { next?.let(vm::openChapter) }, enabled = next != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiText(R.string.manga_next_chapter))
                }
                IconButton(onClick = { sheet = "chapters" }) {
                    Icon(Icons.AutoMirrored.Filled.List, uiText(R.string.fuyu_chapters_count, session.manga.chapters.orEmpty().size))
                }
            }
        } else {
            dev.fuyu.app.ui.reader.ReaderInfoBar(
                uiText(R.string.manga_page_count, state.pageIndex + 1, session.pages.size),
                Modifier.align(Alignment.TopStart)
            )
        }
    }
    if (sheet.isNotEmpty()) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { sheet = "" },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            if (sheet == "settings") {
                Text(uiText(R.string.manga_reader_settings), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                MangaReaderMode.entries.forEach { mode ->
                    dev.fuyu.app.ui.settings.SettingsRadioRow(modeLabel(mode), state.mode == mode) { vm.setMode(mode); sheet = "" }
                }
                androidx.compose.material3.ListItem(headlineContent = { Text(uiText(R.string.manga_trim)) },
                    trailingContent = { androidx.compose.material3.Switch(checked = state.crop, onCheckedChange = { vm.toggleCrop() }) })
                androidx.compose.material3.ListItem(headlineContent = { Text(uiText(R.string.fuyu_bookmarks)) },
                    trailingContent = { Icon(if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null) },
                    modifier = Modifier.clickable { vm.toggleBookmark(session.manga, session.chapter); sheet = "" })
                if (session.manga.publicUrl.startsWith("https://") || session.manga.publicUrl.startsWith("http://")) {
                    androidx.compose.material3.TextButton(onClick = { sheet = ""; onOpenWeb(session.manga.publicUrl) }) {
                        Text(uiText(R.string.manga_open_site))
                    }
                }
            } else {
                val chapters = session.manga.chapters.orEmpty().filter { it.branch == session.chapter.branch }
                Text(uiText(R.string.fuyu_chapters_count, chapters.size), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                androidx.compose.foundation.lazy.LazyColumn {
                    items(chapters.size, key = { chapters[chapters.lastIndex - it].id }) { index ->
                        val chapter = chapters.asReversed()[index]
                        androidx.compose.material3.ListItem(headlineContent = { Text(chapterLabel(chapter)) },
                            modifier = Modifier.clickable { sheet = ""; vm.openChapter(chapter) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(
                                containerColor = if (chapter.id == session.chapter.id) MaterialTheme.colorScheme.primaryContainer else Color.Transparent))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PagedReader(
    session: MangaReaderSession,
    initial: Int,
    mode: MangaReaderMode,
    crop: Boolean,
    onPage: (Int) -> Unit,
    onToggle: () -> Unit,
    onOpenWeb: (String) -> Unit,
    seek: ReaderSeek?,
) {
    val pager = rememberPagerState(initialPage = initial, pageCount = { session.pages.size })
    LaunchedEffect(seek) { seek?.let { pager.scrollToPage(it.index) } }
    LaunchedEffect(session, pager) {
        snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { index ->
            session.setVisible(listOf(index))
        }
    }
    LaunchedEffect(session, pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { index -> onPage(index) }
    }
    LaunchedEffect(session, pager.currentPage) { session.preload(pager.currentPage) }
    if (mode == MangaReaderMode.VERTICAL) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { it }) { index ->
            MangaPageView(session, index, crop, continuous = false, onToggle, onOpenWeb)
        }
    } else {
        HorizontalPager(state = pager, reverseLayout = mode == MangaReaderMode.RTL,
            modifier = Modifier.fillMaxSize(), key = { it }) { index ->
            MangaPageView(session, index, crop, continuous = false, onToggle, onOpenWeb)
        }
    }
}

@Composable
private fun WebtoonReader(
    session: MangaReaderSession,
    initial: Int,
    crop: Boolean,
    onPage: (Int) -> Unit,
    onComplete: () -> Unit,
    onToggle: () -> Unit,
    onOpenWeb: (String) -> Unit,
    seek: ReaderSeek?,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initial)
    LaunchedEffect(seek) { seek?.let { list.scrollToItem(it.index) } }
    LaunchedEffect(session, list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged().collect { indices ->
            session.setVisible(indices)
            if (indices.lastOrNull() == session.pages.lastIndex) onComplete()
        }
    }
    LaunchedEffect(session, list) {
        snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { onPage(it) }
    }
    LaunchedEffect(session, list.firstVisibleItemIndex) { session.preload(list.firstVisibleItemIndex) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
        items(session.pages.size, key = { it }) { index ->
            MangaPageView(session, index, crop, continuous = true, onToggle, onOpenWeb)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MangaPageView(
    session: MangaReaderSession,
    index: Int,
    crop: Boolean,
    continuous: Boolean,
    onToggle: () -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    var cached by remember(session, index) { mutableStateOf<CachedMangaPage?>(null) }
    var error by remember(session, index) { mutableStateOf<Throwable?>(null) }
    var attempt by remember(session, index) { mutableIntStateOf(0) }
    var ratio by remember(session, index) { mutableFloatStateOf(0.7f) }
    LaunchedEffect(session, index, attempt) {
        cached = null
        error = null
        try {
            if (attempt > 0) session.retry(index)
            cached = session.load(index).also { ratio = it.aspectRatio }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        }
    }
    // A conservative placeholder keeps nearby Webtoon pages from stacking at height zero.
    val frame = if (continuous) Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.035f, 8f))
        else Modifier.fillMaxSize()
    Box(frame.background(Color.Black), contentAlignment = Alignment.Center) {
        val page = cached
        val toggle by rememberUpdatedState(onToggle)
        when {
            error != null -> MangaError(error!!, { attempt++ }, onOpenWeb)
            page == null -> CircularProgressIndicator()
            else -> {
                val context = LocalContext.current
                // Decode with bounded dimensions, not an entire chapter or unbounded full-resolution bitmap.
                val request = remember(context, page.file, crop, attempt) {
                    ImageRequest.Builder(context).data(page.file)
                        .size(2048, 4096)
                        .allowHardware(false)
                        .apply { if (crop) transformations(MangaTrimTransformation()) }
                        .memoryCacheKey("fuyu:${page.file.name}:${crop}:${attempt}")
                        .build()
                }
                BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                    val density = LocalDensity.current
                    val width = with(density) { maxWidth.toPx() }
                    val height = with(density) { maxHeight.toPx() }
                    var zoom by remember(session, index) { mutableFloatStateOf(1f) }
                    var offset by remember(session, index) { mutableStateOf(Offset.Zero) }
                    val transform = rememberTransformableState { zoomChange, panChange, _ ->
                        val next = (zoom * zoomChange).coerceIn(1f, 4f)
                        val maxX = width * (next - 1f) / 2f
                        val maxY = height * (next - 1f) / 2f
                        val moved = offset + panChange
                        zoom = next
                        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = uiText(R.string.manga_page_number, index + 1),
                        contentScale = ContentScale.Fit,
                        onSuccess = { success ->
                            if (continuous && crop) {
                                val image = success.result.image
                                if (image.width > 0 && image.height > 0) ratio = image.width.toFloat() / image.height
                            } else if (continuous) ratio = page.aspectRatio
                        },
                        onError = { failure -> error = failure.result.throwable },
                        modifier = Modifier.fillMaxSize()
                            .transformable(transform, canPan = { zoom > 1f })
                            .pointerInput(session, index) {
                                detectTapGestures(
                                    onTap = { toggle() },
                                    onDoubleTap = {
                                        zoom = if (zoom > 1f) 1f else 2f
                                        offset = Offset.Zero
                                    },
                                )
                            }
                            .graphicsLayer {
                                scaleX = zoom; scaleY = zoom
                                translationX = offset.x; translationY = offset.y
                            },
                    )
                }
            }
        }
    }
}

internal fun modeLabel(mode: MangaReaderMode): String = uiText(when (mode) {
    MangaReaderMode.LTR -> R.string.manga_mode_ltr
    MangaReaderMode.RTL -> R.string.manga_mode_rtl
    MangaReaderMode.VERTICAL -> R.string.manga_mode_vertical
    MangaReaderMode.WEBTOON -> R.string.manga_mode_webtoon
})
