// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
    var settings by remember { mutableStateOf(false) }
    val modes = MangaReaderMode.entries
    DisposableEffect(session) {
        onDispose { session.setVisible(emptyList()) }
    }
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            if (controls) TopAppBar(
                title = {
                    Column {
                        Text(chapterLabel(session.chapter), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(uiText(R.string.manga_page_count, state.pageIndex + 1, session.pages.size),
                            style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.manga_back))
                } },
                actions = {
                    Box {
                        IconButton(onClick = { settings = true }) {
                            Icon(Icons.Default.Settings, uiText(R.string.manga_reader_settings))
                        }
                        DropdownMenu(expanded = settings, onDismissRequest = { settings = false }) {
                            modes.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text((if (state.mode == mode) "✓  " else "") + modeLabel(mode)) },
                                    onClick = { vm.setMode(mode); settings = false },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text((if (state.crop) "✓  " else "") + uiText(R.string.manga_trim)) },
                                onClick = { vm.toggleCrop(); settings = false },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (controls) Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val previous = vm.adjacentChapter(-1)
                val next = vm.adjacentChapter(1)
                TextButton(onClick = { previous?.let(vm::openChapter) }, enabled = previous != null) {
                    Text(uiText(R.string.manga_previous_chapter))
                }
                TextButton(onClick = { next?.let(vm::openChapter) }, enabled = next != null) {
                    Text(uiText(R.string.manga_next_chapter))
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            // Recreate only the viewport on mode changes, preserving the logical page index.
            key(session.chapter.id, state.mode) {
                val initial = remember { state.pageIndex.coerceIn(session.pages.indices) }
                if (state.mode == MangaReaderMode.WEBTOON) {
                    WebtoonReader(session, initial, state.crop, vm::selectPage, vm::completeChapter, { controls = !controls }, onOpenWeb)
                } else {
                    PagedReader(session, initial, state.mode, state.crop, vm::selectPage, { controls = !controls }, onOpenWeb)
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
) {
    val pager = rememberPagerState(initialPage = initial, pageCount = { session.pages.size })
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
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initial)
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
