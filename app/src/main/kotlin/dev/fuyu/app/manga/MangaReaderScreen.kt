// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Slider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import dev.fuyu.app.MainActivity
import dev.fuyu.app.ui.ReaderOptionsSection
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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.isActive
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun MangaReaderScreen(
    state: MangaState,
    vm: MangaViewModel,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val session = state.session ?: return
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            var last = android.os.SystemClock.elapsedRealtime()
            fun flush() {
                val now = android.os.SystemClock.elapsedRealtime()
                vm.recordReadingTime(session.manga, (now - last).coerceIn(0, 60_000))
                last = now
            }
            try {
                while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    kotlinx.coroutines.delay(15_000)
                    flush()
                }
            } finally { flush() }
        }
    }
    var controls by rememberSaveable { mutableStateOf(true) }
    var sheet by remember { mutableStateOf("") }
    var seek by remember(session) { mutableStateOf<ReaderSeek?>(null) }
    var drag by remember(session) { mutableStateOf<Float?>(null) }
    var autoScroll by remember(session) { mutableStateOf(false) }
    val prefs by vm.readerPreferences.collectAsStateWithLifecycle()
    val preloadPrompt by vm.preloadPrompt.collectAsStateWithLifecycle()
    if (preloadPrompt) androidx.compose.material3.AlertDialog(
        onDismissRequest = { vm.answerPreloadPrompt(false) },
        title = { androidx.compose.material3.Text(uiText(R.string.preload_network_policy)) },
        text = { androidx.compose.material3.Text(uiText(R.string.preload_network_prompt)) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.answerPreloadPrompt(true) }) {
            androidx.compose.material3.Text(uiText(R.string.action_apply)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.answerPreloadPrompt(false) }) {
            androidx.compose.material3.Text(uiText(R.string.action_cancel)) } },
    )
    fun seekPage(index: Int) {
        if (index in session.pages.indices) seek = ReaderSeek(index, (seek?.revision ?: 0) + 1)
    }
    fun move(delta: Int) {
        val index = state.pageIndex + delta
        if (index in session.pages.indices) seekPage(index)
        else vm.adjacentChapter(delta)?.let(vm::openChapter)
    }
    fun tap(x: Float, y: Float) {
        val action = if (prefs.customZones) prefs.zones[tapZone(x, y)] else when (state.mode) {
            MangaReaderMode.LTR, MangaReaderMode.RTL -> when {
                x < .33f -> if (state.mode == MangaReaderMode.RTL) ReaderTap.NEXT else ReaderTap.PREVIOUS
                x > .67f -> if (state.mode == MangaReaderMode.RTL) ReaderTap.PREVIOUS else ReaderTap.NEXT
                else -> ReaderTap.MENU
            }
            else -> ReaderTap.MENU
        }
        when (action) {
            ReaderTap.MENU -> controls = !controls
            ReaderTap.PREVIOUS -> move(-1)
            ReaderTap.NEXT -> move(1)
            ReaderTap.PREVIOUS_CHAPTER -> vm.adjacentChapter(-1)?.let(vm::openChapter)
            ReaderTap.NEXT_CHAPTER -> vm.adjacentChapter(1)?.let(vm::openChapter)
            ReaderTap.NONE -> Unit
        }
    }
    val currentMove by rememberUpdatedState<(Int) -> Unit> { move(it) }
    val currentVolume by rememberUpdatedState(prefs.volume)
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
    DisposableEffect(activity, prefs.awake, prefs.lockOrientation, prefs.brightness) {
        val window = activity?.window
        val oldFlags = window?.attributes?.flags ?: 0
        val oldBrightness = window?.attributes?.screenBrightness ?: -1f
        val oldOrientation = activity?.requestedOrientation
        if (prefs.awake) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (prefs.lockOrientation) activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
        if (prefs.brightness >= 0f && window != null) {
            window.attributes = window.attributes.apply { screenBrightness = prefs.brightness.coerceIn(.01f, 1f) }
        }
        onDispose {
            if (prefs.awake && oldFlags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0)
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null) window.attributes = window.attributes.apply { screenBrightness = oldBrightness }
            if (prefs.lockOrientation && oldOrientation != null) activity?.requestedOrientation = oldOrientation
        }
    }
    DisposableEffect(activity) {
        val host = activity as? MainActivity
        val handler: (android.view.KeyEvent) -> Boolean = { event ->
            val delta = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> -1
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> 1
                else -> 0
            }
            if (currentVolume && delta != 0) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) currentMove(delta)
                true
            } else false
        }
        host?.readerKeyHandler = handler
        onDispose { if (host?.readerKeyHandler === handler) host.readerKeyHandler = null }
    }
    // Window state belongs to the reader lifetime. Changing controls must never
    // run the cleanup between a hide and a show.
    DisposableEffect(activity, view) {
        val window = activity?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view)
        val oldStatusVisible = insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars()) ?: true
        val oldNavigationVisible = insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.navigationBars()) ?: true
        val oldStatusAppearance = controller?.isAppearanceLightStatusBars ?: false
        val oldBehavior = controller?.systemBarsBehavior
        // The app theme can update the window on recomposition. Enforce the
        // reader's light status icons just before drawing the black status area.
        val observer = view.viewTreeObserver
        val preDraw = android.view.ViewTreeObserver.OnPreDrawListener {
            if (controller?.isAppearanceLightStatusBars == true) controller.isAppearanceLightStatusBars = false
            true
        }
        observer.addOnPreDrawListener(preDraw)
        controller?.isAppearanceLightStatusBars = false
        onDispose {
            if (observer.isAlive) observer.removeOnPreDrawListener(preDraw)
            else if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnPreDrawListener(preDraw)
            if (controller != null) {
                controller.isAppearanceLightStatusBars = oldStatusAppearance
                if (oldBehavior != null) controller.systemBarsBehavior = oldBehavior
                val status = androidx.core.view.WindowInsetsCompat.Type.statusBars()
                val navigation = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
                if (oldStatusVisible) controller.show(status) else controller.hide(status)
                if (oldNavigationVisible) controller.show(navigation) else controller.hide(navigation)
            }
        }
    }
    LaunchedEffect(activity, view, controls) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (controls) controller.show(bars) else {
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(bars)
        }
    }
    val chapterList = state.manga?.chapters.orEmpty()
    val neighbors = remember(chapterList, session.chapter) { chapterNeighbors(chapterList, session.chapter) }
    DisposableEffect(session) { onDispose { session.setVisible(emptyList()) } }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black)) {
        key(session.chapter.id, state.mode) {
            val initial = remember { state.pageIndex.coerceIn(session.pages.indices) }
            if (state.mode == MangaReaderMode.WEBTOON) {
                WebtoonReader(session, initial, state.crop, vm::selectPage, vm::completeChapter, ::tap, onOpenWeb, seek,
                    autoScroll, prefs.autoSpeed, { autoScroll = false })
            } else {
                PagedReader(session, initial, state.mode, state.crop, vm::selectPage, ::tap, onOpenWeb, seek)
            }
        }
        if (controls) {
            Box(Modifier.align(Alignment.TopCenter)) {
                androidx.compose.material3.TopAppBar(
                    title = {
                        Column {
                            Text(displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(chapterLabel(session.chapter), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.manga_back)) } },
                    actions = { IconButton(onClick = { sheet = "settings" }) {
                        Icon(Icons.Default.MoreVert, uiText(R.string.manga_reader_settings))
                    } },
                    // System bars animate their insets. Keep the panel's position
                    // fixed while Android independently shows the status icons.
                    windowInsets = WindowInsets.statusBarsIgnoringVisibility
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
                // Android draws its own status icons on this background.
                Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBarsIgnoringVisibility)
                    .background(Color.Black))
            }
            val previous = neighbors.previous
            val next = neighbors.next
            Box(Modifier.align(Alignment.BottomCenter)) {
            ReaderBottomBar(
                previousEnabled = previous != null, nextEnabled = next != null,
                chaptersEnabled = session.manga.chapters.orEmpty().isNotEmpty(),
                siteEnabled = session.manga.publicUrl.startsWith("https://") || session.manga.publicUrl.startsWith("http://"),
                page = drag ?: state.pageIndex.toFloat(), lastPage = session.pages.lastIndex,
                onPrevious = { previous?.let(vm::openChapter) }, onNext = { next?.let(vm::openChapter) },
                onChapters = { sheet = "chapters" }, onSite = { onOpenWeb(session.manga.publicUrl) },
                onPageChange = { drag = it },
                onPageChangeFinished = {
                    drag?.let { seek = ReaderSeek(it.toInt().coerceIn(session.pages.indices), (seek?.revision ?: 0) + 1) }
                    drag = null
                },
            )
            }
        }
        if (!controls) {
            dev.fuyu.app.ui.reader.ReaderInfoBar(
                uiText(R.string.manga_page_count, state.pageIndex + 1, session.pages.size),
                Modifier.align(Alignment.TopStart)
            )
        }
    }
    if (sheet == "chapters") {
        val chapters = remember(chapterList, session.chapter) { chapterSequence(chapterList, session.chapter).asReversed() }
        val current = remember(chapters, session.chapter) { chapters.indexOfFirst { it.id == session.chapter.id } }
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { sheet = "" },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { ReaderSheetHandle() },
        ) {
            dev.fuyu.app.ui.ApplyDialogSystemBars(
                navigationBackground = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
                statusBackground = Color.Black,
            )
            val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
            LazyColumn(state = list, modifier = Modifier.fillMaxHeight(0.7f)) {
                itemsIndexed(chapters, key = { _, chapter -> chapter.id }) { index, chapter ->
                    androidx.compose.material3.ListItem(
                        headlineContent = { Text(chapterLabel(chapter), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.clickable {
                            sheet = ""
                            if (index != current) vm.openChapter(chapter)
                        },
                        colors = if (index == current) androidx.compose.material3.ListItemDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ) else androidx.compose.material3.ListItemDefaults.colors(),
                    )
                }
            }
        }
    } else if (sheet.isNotEmpty()) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { sheet = "" },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { ReaderSheetHandle() },
        ) {
            dev.fuyu.app.ui.ApplyDialogSystemBars(
                navigationBackground = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
                statusBackground = Color.Black,
            )
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
                when (sheet) {
                    "settings" -> {
                        ReaderMenuRow(if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            uiText(R.string.fuyu_bookmarks)) { vm.toggleBookmark(session.manga, session.chapter); sheet = "" }
                        ReaderMenuRow(Icons.Default.Tune, uiText(R.string.fuyu_reader_mode)) { sheet = "modes" }
                        ReaderMenuRow(Icons.Default.Crop, uiText(R.string.manga_trim)) { vm.toggleCrop(); sheet = "" }
                        if (state.mode == MangaReaderMode.WEBTOON) ReaderMenuRow(Icons.Default.Timer, uiText(R.string.reader_auto_scroll)) {
                            autoScroll = !autoScroll; sheet = ""
                        }
                        ReaderMenuRow(Icons.Default.Settings, uiText(R.string.manga_reader_settings)) { sheet = "options" }
                        ReaderMenuRow(Icons.Default.RestartAlt, uiText(R.string.settings_reset)) { vm.resetTitleReader(); sheet = "" }
                    }
                    "modes" -> MangaReaderMode.entries.forEach { mode ->
                        dev.fuyu.app.ui.settings.SettingsRadioRow(modeLabel(mode), state.mode == mode) {
                            vm.setMode(mode); sheet = ""
                        }
                    }
                    "options" -> {
                        dev.fuyu.app.ui.ReaderSwitch(R.string.reader_auto_scroll, autoScroll) { autoScroll = it; sheet = "" }
                        Text(uiText(R.string.reader_auto_speed), Modifier.padding(horizontal = 16.dp))
                        Slider(prefs.autoSpeed, { vm.setReaderPreferences(prefs.copy(autoSpeed = it)) },
                            valueRange = 10f..300f, modifier = Modifier.padding(horizontal = 16.dp))
                        ReaderOptionsSection(vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderSheetHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(32.dp).height(4.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
    }
}

@Composable
private fun ReaderMenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String,
    enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.alpha(if (enabled) 1f else 0.4f))
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.alpha(if (enabled) 1f else 0.4f))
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
    onTap: (Float, Float) -> Unit,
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
            MangaPageView(session, index, crop, continuous = false, onTap, onOpenWeb)
        }
    } else {
        HorizontalPager(state = pager, reverseLayout = mode == MangaReaderMode.RTL,
            modifier = Modifier.fillMaxSize(), key = { it }) { index ->
            MangaPageView(session, index, crop, continuous = false, onTap, onOpenWeb)
        }
    }
}

@Composable
private fun WebtoonReader(
    session: MangaReaderSession, initial: Int, crop: Boolean,
    onPage: (Int) -> Unit, onComplete: () -> Unit, onTap: (Float, Float) -> Unit,
    onOpenWeb: (String) -> Unit, seek: ReaderSeek?, autoScroll: Boolean, speed: Float, onStop: () -> Unit,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initial)
    var zoom by remember(session) { mutableFloatStateOf(1f) }
    var left by remember(session) { mutableFloatStateOf(0f) }
    var zoomedPage by remember(session) { mutableStateOf<Int?>(null) }
    var gesturePage by remember(session) { mutableStateOf<Int?>(null) }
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
    LaunchedEffect(autoScroll, session, speed) {
        if (autoScroll) {
            var previous = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val delta = ((now - previous) / 1_000_000_000f).coerceIn(0f, .1f) * speed
                previous = now
                if (list.scrollBy(delta) == 0f && !list.canScrollForward) { onStop(); break }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val viewportWidth = maxWidth
        val width = with(density) { viewportWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        fun pageAt(center: Offset) = list.layoutInfo.visibleItemsInfo.firstOrNull {
            center.y >= it.offset && center.y < it.offset + it.size
        }
        fun transform(center: Offset, pan: Offset, factor: Float) {
            val anchor = pageAt(center) ?: return
            val index = gesturePage ?: anchor.index.also { gesturePage = it }
            if (anchor.index != index) return
            if (factor == 1f && index != zoomedPage) return
            val previous = if (index == zoomedPage) zoom else 1f
            val previousLeft = if (index == zoomedPage) left else 0f
            val next = (previous * factor).coerceIn(1f, 4f)
            val actual = next / previous
            if (anchor.size > 0 && (actual != 1f || pan.y != 0f)) {
                val fraction = ((center.y - anchor.offset) / anchor.size).coerceIn(0f, 1f)
                val target = (anchor.size * actual * fraction - center.y - pan.y).roundToInt()
                list.requestScrollToItem(anchor.index, if (anchor.index == 0) target.coerceAtLeast(0) else target)
            }
            left = (center.x - (center.x - previousLeft) * actual + pan.x).coerceIn(-width * (next - 1f), 0f)
            zoom = next
            zoomedPage = index.takeIf { next > 1f }
        }
        val gesture = Modifier.fillMaxSize().readerGestures(
            canPan = { zoom > 1f }, horizontalOnly = true, onTouch = { gesturePage = null; onStop() },
            onTransform = ::transform,
            onTap = { p -> if (width > 0 && height > 0) onTap(p.x / width, p.y / height) },
            onDoubleTap = { p ->
                gesturePage = null
                val index = pageAt(p)?.index
                transform(p, Offset.Zero, if (index == zoomedPage && zoom > 1f) 1f / zoom else 2f)
            },
        )
        Box(gesture) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                items(session.pages.size, key = { it }) { index ->
                    MangaPageView(session, index, crop, continuous = true, onTap, onOpenWeb,
                        continuousZoom = if (index == zoomedPage) zoom else 1f,
                        continuousLeft = if (index == zoomedPage) left else 0f)
                }
            }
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
    onTap: (Float, Float) -> Unit,
    onOpenWeb: (String) -> Unit,
    continuousZoom: Float = 1f,
    continuousLeft: Float = 0f,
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
    val frame = if (continuous) Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.035f, 8f) / continuousZoom)
        else Modifier.fillMaxSize()
    Box(frame.background(Color.Black), contentAlignment = Alignment.Center) {
        val page = cached
        when {
            error != null -> MangaError(error!!, { attempt++ }, onOpenWeb)
            page == null -> CircularProgressIndicator()
            else -> {
                val context = LocalContext.current
                var useTiles by remember(page.file, crop, attempt) {
                    mutableStateOf(page.height > 4096 && page.height > page.width * 2L)
                }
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
                    fun transform(center: Offset, pan: Offset, factor: Float) {
                        val next = (zoom * factor).coerceIn(1f, 4f)
                        val point = center - Offset(width / 2f, height / 2f)
                        val moved = (offset - point) * (next / zoom) + point + pan
                        val maxX = width * (next - 1f) / 2f
                        val maxY = height * (next - 1f) / 2f
                        zoom = next
                        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                    }
                    val gestures = if (continuous) Modifier else Modifier.readerGestures(
                        canPan = { zoom > 1f }, horizontalOnly = false, onTransform = ::transform,
                        onTap = { p -> if (width > 0 && height > 0) onTap(p.x / width, p.y / height) },
                        onDoubleTap = { p -> transform(p, Offset.Zero, if (zoom > 1f) 1f / zoom else 2f) },
                    )
                    val imageModifier = if (continuous) {
                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                            .width(maxWidth * continuousZoom).fillMaxHeight()
                            .offset { IntOffset(continuousLeft.roundToInt(), 0) }
                    } else Modifier.fillMaxSize().then(gestures).graphicsLayer {
                        scaleX = zoom; scaleY = zoom
                        translationX = offset.x; translationY = offset.y
                    }
                    if (useTiles) {
                        MangaTiledImage(page, continuous, crop, imageModifier, uiText(R.string.manga_page_number, index + 1),
                            onRatio = { ratio = it }, onFailure = { useTiles = false })
                    } else {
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
                            modifier = imageModifier,
                        )
                    }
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
