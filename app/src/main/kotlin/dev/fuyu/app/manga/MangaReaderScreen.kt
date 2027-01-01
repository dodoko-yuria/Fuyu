// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material.icons.filled.NavigateNext
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import dev.fuyu.app.reader.ReaderRefreshRateController
import dev.fuyu.app.reader.readerRefreshTouches
import dev.fuyu.app.reader.erase.HiddenImagesStore
import dev.fuyu.app.reader.erase.PageMask
import dev.fuyu.app.reader.pace.ReaderPaceTracker
import dev.fuyu.app.reader.pace.AutoscrollFrameMath
import dev.fuyu.app.reader.pace.AutoscrollPace
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

private data class ReaderSeek(val index: Int, val revision: Int)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun MangaReaderScreen(
    state: MangaState,
    vm: MangaViewModel,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
    readerSettingsOpen: Boolean,
    onReaderSettings: () -> Unit,
) {
    val session = state.session ?: return
    val activeChapter = state.chapter ?: session.chapter
    val chapterPageCount = session.chapterPageCount(activeChapter.id).coerceAtLeast(1)
    val book = remember(session) {
        if (session.manga.source == LocalMangaSource) vm.localBook(session.manga.id) else null
    }
    var bookOutline by remember(session) { mutableStateOf(false) }
    val sheetContainer = if (MaterialTheme.colorScheme.background == Color.Black) Color.Black
        else androidx.compose.material3.BottomSheetDefaults.ContainerColor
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
    var webProgress by remember(session) { mutableStateOf<Float?>(null) }
    var scaling by remember(session) { mutableStateOf(false) }
    BackHandler(enabled = sheet == "seek") { sheet = "settings" }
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
        if (index in 0 until session.pageCount) seek = ReaderSeek(index, (seek?.revision ?: 0) + 1)
    }
    fun move(delta: Int) {
        val double = state.mode == MangaReaderMode.DOUBLE_LTR || state.mode == MangaReaderMode.DOUBLE_RTL
        val spreads = if (double) readerSpreads(session.chapterPageCount(activeChapter.id),
            (0 until session.chapterPageCount(activeChapter.id)).filter { i ->
                session.pageIndex(activeChapter.id, i)?.let(session::readyPage)?.aspectRatio?.let { it > 1f } == true
            }.toSet()) else emptyList()
        val index = if (double) spreadStep(spreads, state.pageIndex, delta) ?: -1 else state.pageIndex + delta
        if (index in 0 until session.chapterPageCount(activeChapter.id))
            session.pageIndex(activeChapter.id, index)?.let(::seekPage)
        else vm.adjacentChapter(delta)?.let(vm::openChapter)
    }
    fun tap(x: Float, y: Float) {
        val action = if (prefs.customZones) prefs.zones[tapZone(x, y)] else when (state.mode) {
            MangaReaderMode.LTR, MangaReaderMode.RTL, MangaReaderMode.DOUBLE_LTR, MangaReaderMode.DOUBLE_RTL -> when {
                x < .33f -> if (state.mode == MangaReaderMode.RTL || state.mode == MangaReaderMode.DOUBLE_RTL) ReaderTap.NEXT else ReaderTap.PREVIOUS
                x > .67f -> if (state.mode == MangaReaderMode.RTL || state.mode == MangaReaderMode.DOUBLE_RTL) ReaderTap.PREVIOUS else ReaderTap.NEXT
                else -> ReaderTap.MENU
            }
            else -> ReaderTap.MENU
        }
        when (action) {
            ReaderTap.MENU -> { controls = !controls; if (controls) autoScroll = false }
            ReaderTap.SHOW_MENU -> { controls = true; autoScroll = false }
            ReaderTap.PREVIOUS -> move(-1)
            ReaderTap.NEXT -> move(1)
            ReaderTap.PREVIOUS_CHAPTER -> vm.adjacentChapter(-1)?.let(vm::openChapter)
            ReaderTap.NEXT_CHAPTER -> vm.adjacentChapter(1)?.let(vm::openChapter)
            ReaderTap.NONE -> Unit
        }
    }
    val currentMove by rememberUpdatedState<(Int) -> Unit> { move(it) }
    val currentVolume by rememberUpdatedState(prefs.volume && sheet.isEmpty() && !preloadPrompt && !readerSettingsOpen)
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val displayTitle = overrides[mangaKey(session.manga.source.name, session.manga.id)]?.title ?: session.manga.title
    val marks by vm.bookmarks.collectAsStateWithLifecycle()
    val bookmarked = marks.any { vm.bookmarkOnPage(it, session, activeChapter.id, state.pageIndex) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val imageExports = remember(context) { ReaderImageExports(context) }
    val view = androidx.compose.ui.platform.LocalView.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var saving by remember(session) { mutableStateOf(false) }
    val eraseViewports = remember(session, state.mode) { ReaderEraseViewports() }
    val readyPages by session.ready.collectAsStateWithLifecycle()
    var eraseRequest by remember(session) { mutableStateOf<EraseRequest?>(null) }
    fun savePage() {
        if (saving) return
        if (session.pageIndex(activeChapter.id, state.pageIndex) == null) return
        scope.launch {
            saving = true
            try {
                val result = imageExports.export(session, activeChapter.id, listOf(state.pageIndex)) { _, _ -> }
                if (result.failed.isNotEmpty()) throw java.io.IOException("Page export failed")
                android.widget.Toast.makeText(context, uiText(R.string.kt_page_saved), android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                android.widget.Toast.makeText(context, uiText(R.string.kt_save_failed), android.widget.Toast.LENGTH_SHORT).show()
            } finally { saving = false }
        }
    }
    fun sharePage() {
        if (saving) return
        scope.launch {
            saving = true
            try {
                val intent = imageExports.shareIntent(session, activeChapter.id, listOf(state.pageIndex))
                context.startActivity(android.content.Intent.createChooser(intent, null))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                android.widget.Toast.makeText(context, uiText(R.string.fuyu_share_failed), android.widget.Toast.LENGTH_LONG).show()
            } finally { saving = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) savePage()
    }
    fun requestSave() {
        if (android.os.Build.VERSION.SDK_INT <= 28 && androidx.core.content.ContextCompat.checkSelfPermission(context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else savePage()
    }
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val chapterKey = mangaKey(session.manga.source.name, session.manga.id, activeChapter.id)
    val downloaded = downloads.any { it.key == chapterKey }
    val downloading = tasks.containsKey(chapterKey)
    val activity = remember(context) {
        var c: android.content.Context = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        c as? android.app.Activity
    }
    val pace = remember(context, session) { ReaderPaceTracker(context) }
    val paceStatus by pace.state.collectAsStateWithLifecycle()
    val canLearn = prefs.adaptivePace && !controls && sheet.isEmpty() && !readerSettingsOpen && !autoScroll && !scaling
    LaunchedEffect(pace, lifecycle, canLearn) {
        if (canLearn) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            pace.setRunning(true)
            try { kotlinx.coroutines.awaitCancellation() } finally { pace.setRunning(false) }
        } else pace.setRunning(false)
    }
    LaunchedEffect(pace, activeChapter.id, state.pageIndex, state.mode) {
        if (state.mode != MangaReaderMode.WEBTOON) pace.page(activeChapter.id, state.pageIndex)
    }
    val refresh = remember(activity, view) { activity?.let { ReaderRefreshRateController(it, view) } }
    DisposableEffect(refresh, lifecycle) {
        if (refresh != null) lifecycle.addObserver(refresh)
        onDispose { if (refresh != null) { lifecycle.removeObserver(refresh); refresh.reset() } }
    }
    LaunchedEffect(refresh, autoScroll, prefs.autoSpeed) { refresh?.autoscroll(if (autoScroll) prefs.autoSpeed else 0f) }
    DisposableEffect(activity) {
        val original = activity?.requestedOrientation
        onDispose { if (original != null && activity?.requestedOrientation != original) activity?.requestedOrientation = original }
    }
    LaunchedEffect(activity, prefs.orientation) {
        val orientation = when (prefs.orientation) {
            ReaderOrientation.SYSTEM -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ReaderOrientation.PORTRAIT -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            ReaderOrientation.LANDSCAPE -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            ReaderOrientation.LOCK_CURRENT -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
        }
        if (activity != null && activity.requestedOrientation != orientation) activity.requestedOrientation = orientation
    }
    DisposableEffect(activity, prefs.awake, prefs.brightness) {
        val window = activity?.window
        val oldFlags = window?.attributes?.flags ?: 0
        val oldBrightness = window?.attributes?.screenBrightness ?: -1f
        if (prefs.awake) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (prefs.brightness >= 0f && window != null) {
            window.attributes = window.attributes.apply { screenBrightness = prefs.brightness.coerceIn(.01f, 1f) }
        }
        onDispose {
            if (prefs.awake && oldFlags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0)
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null) window.attributes = window.attributes.apply { screenBrightness = oldBrightness }
        }
    }
    DisposableEffect(activity, prefs.volumeInverted) {
        val host = activity as? MainActivity
        val handler: (android.view.KeyEvent) -> Boolean = { event ->
            val delta = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> -1
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> 1
                else -> 0
            }
            if (currentVolume && delta != 0) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) currentMove(volumeNavigationStep(delta, prefs.volumeInverted))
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
    LaunchedEffect(autoScroll, session, state.mode, state.pageIndex, prefs.autoSpeed, prefs.adaptivePace, paceStatus) {
        if (autoScroll && state.mode != MangaReaderMode.WEBTOON) {
            val delayMs = if (prefs.adaptivePace) paceStatus.paged.value?.let(AutoscrollPace::pagedDelayMs) else null
            kotlinx.coroutines.delay(delayMs ?: (360_000f / prefs.autoSpeed).toLong())
            if (state.pageIndex < chapterPageCount - 1) move(1) else autoScroll = false
        }
    }
    var flash by remember(session) { mutableStateOf(false) }
    val lastEinkPage = remember(session) { arrayOfNulls<Pair<Long, Int>>(1) }
    val einkChanges = remember(session) { intArrayOf(0) }
    LaunchedEffect(session, activeChapter.id, state.pageIndex, prefs.eink, prefs.einkInterval, prefs.einkDuration) {
        val page = activeChapter.id to state.pageIndex
        val previous = lastEinkPage[0]
        lastEinkPage[0] = page
        if (!prefs.eink) { flash = false; einkChanges[0] = 0 }
        else if (previous != null && previous != page) {
            einkChanges[0]++
            if (einkRefreshDue(einkChanges[0], prefs.einkInterval)) {
                flash = true
                try { kotlinx.coroutines.delay(prefs.einkDuration.toLong()) } finally { flash = false }
            }
        }
    }
    val chapterList = state.manga?.chapters.orEmpty()
    val neighbors = remember(chapterList, activeChapter) { chapterNeighbors(chapterList, activeChapter) }
    DisposableEffect(session) { onDispose { session.setVisible(emptyList()) } }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black).readerRefreshTouches(refresh)) {
        key(session.chapter.id, state.mode) {
            val initial = state.pageIndex.coerceIn(0, chapterPageCount - 1)
            if (state.mode == MangaReaderMode.WEBTOON) {
                val initialOffset = remember(session, state.mode) { vm.readerOffset(session, activeChapter.id, initial) }
                WebtoonReader(
                    session = session,
                    initialChapterId = activeChapter.id,
                    initial = initial,
                    crop = state.crop,
                    display = state.display,
                    initialOffset = initialOffset,
                    onPage = { vm.selectPage(it, completeOnLast = false) },
                    onOffset = { index, offset -> vm.recordPageOffset(session, index, offset) },
                    onComplete = { id -> vm.completeChapter(id) },
                    onTap = ::tap,
                    onOpenWeb = onOpenWeb,
                    seek = seek,
                    autoScroll = autoScroll,
                    speed = prefs.autoSpeed,
                    onStop = { autoScroll = false },
                    eraseViewports = eraseViewports,
                    paceRate = if (prefs.adaptivePace) paceStatus.webtoon.value else null,
                    onManualScroll = { delta, width, height, chapter -> pace.scroll(delta, width, height, chapter) },
                    onScrolling = { refresh?.scroll(it && !autoScroll) }, onZoom = { scaling = it },
                    onProgress = { webProgress = it },
                    onNeedAdjacent = { index, direction ->
                        if (!prefs.manualWebtoon) vm.preloadWebtoonNeighbor(session, index, direction)
                    },
                    manualBoundary = prefs.manualWebtoon,
                    onBoundary = { direction -> vm.adjacentChapter(direction)?.let(vm::openChapter) },
                )
            } else if (state.mode == MangaReaderMode.DOUBLE_LTR || state.mode == MangaReaderMode.DOUBLE_RTL) {
                DoublePagedReader(session, activeChapter.id, initial, state.mode == MangaReaderMode.DOUBLE_RTL,
                    eraseViewports, state.crop, state.display, { vm.selectPage(it) }, ::tap, onOpenWeb,
                    seek, { autoScroll = false }, { refresh?.scroll(it) }, { scaling = it })
            } else {
                PagedReader(
                    session = session,
                    chapterId = activeChapter.id,
                    initial = initial,
                    mode = state.mode,
                    eraseViewports = eraseViewports,
                    crop = state.crop,
                    display = state.display,
                    onPage = { vm.selectPage(it) },
                    onTap = ::tap,
                    onOpenWeb = onOpenWeb,
                    seek = seek, onStop = { autoScroll = false }, onScrolling = { refresh?.scroll(it) },
                    onZoom = { scaling = it },
                )
            }
        }
        if (bookOutline && book != null) {
            BookContentsDialog(book.outline, { bookOutline = false }) { link ->
                session.pageIndex(activeChapter.id, link.page)?.let(::seekPage)
                bookOutline = false
            }
        }
        if (flash && prefs.eink) Box(Modifier.fillMaxSize().background(if (prefs.einkWhite) Color.White else Color.Black))
        if (controls) {
            Box(Modifier.align(Alignment.TopCenter)) {
                androidx.compose.material3.TopAppBar(
                    title = {
                        Column {
                            Text(displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(chapterLabel(activeChapter), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.manga_back)) } },
                    actions = {
                        if (book?.outline?.isNotEmpty() == true) IconButton(onClick = { bookOutline = true }) {
                            Icon(Icons.Default.MenuBook, uiText(R.string.book_contents))
                        }
                        IconButton(onClick = { sheet = "settings" }) {
                            Icon(Icons.Default.MoreVert, uiText(R.string.manga_reader_settings))
                        }
                    },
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
                page = drag ?: state.pageIndex.toFloat(), lastPage = chapterPageCount - 1,
                onPrevious = { previous?.let(vm::openChapter) }, onNext = { next?.let(vm::openChapter) },
                onChapters = { sheet = "chapters" }, onSite = { onOpenWeb(session.manga.publicUrl) },
                onPageChange = { drag = it },
                onPageChangeFinished = {
                    drag?.let { target ->
                        session.pageIndex(activeChapter.id, target.toInt().coerceIn(0, chapterPageCount - 1))
                            ?.let { seek = ReaderSeek(it, (seek?.revision ?: 0) + 1) }
                    }
                    drag = null
                },
            )
            }
        }
        if (!controls) {
            val sequence = chapterSequence(chapterList, activeChapter)
            val progress = readerProgress(sequence.indexOfFirst { it.id == activeChapter.id }, sequence.size,
                state.pageIndex, chapterPageCount)
            val chapter = progress.first
            val percent = if (state.mode == MangaReaderMode.WEBTOON && webProgress != null)
                (webProgress!! * 100).toInt().coerceIn(0, 100) else progress.second
            val left = if (chapter != null && percent != null) uiText(R.string.kt_reader_progress, chapter.first, chapter.second, percent)
                else if (percent != null) "$percent%" else "—"
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                dev.fuyu.app.ui.reader.ReaderInfoBar(left, Modifier.align(Alignment.TopStart))
            }
        }
    }
    eraseRequest?.let { request -> EraseEditor(request) { eraseRequest = null } }
    if (sheet == "gallery") {
        ReaderGalleryScreen(session, activeChapter.id, state.pageIndex, onOpen = { page ->
            session.pageIndex(activeChapter.id, page)?.let(::seekPage)
            sheet = ""
        }, onBack = { sheet = "" })
    } else if (sheet == "chapters") {
        val chapters = remember(chapterList, activeChapter) { chapterSequence(chapterList, activeChapter).asReversed() }
        val current = remember(chapters, activeChapter) { chapters.indexOfFirst { it.id == activeChapter.id } }
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { sheet = "" },
            containerColor = sheetContainer,
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { ReaderSheetHandle() },
        ) {
            dev.fuyu.app.ui.ApplyDialogSystemBars(
                navigationBackground = sheetContainer,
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
            onDismissRequest = { sheet = if (sheet == "seek") "settings" else "" },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = sheetContainer,
            dragHandle = { ReaderSheetHandle() },
        ) {
            dev.fuyu.app.ui.ApplyDialogSystemBars(
                navigationBackground = sheetContainer,
                statusBackground = Color.Black,
            )
            Column(Modifier.fillMaxWidth().testTag("reader-menu-sheet")
                .verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
                when (sheet) {
                    "settings" -> {
                        ReaderMenuRow(if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            uiText(if (bookmarked) R.string.kt_remove_bookmark else R.string.kt_add_bookmark)) {
                            vm.togglePageBookmark(session, activeChapter.id, state.pageIndex); sheet = ""
                        }
                        ReaderMenuRow(Icons.Default.Download, uiText(when {
                            downloaded -> R.string.kt_downloaded
                            downloading -> R.string.kt_downloading
                            else -> R.string.kt_download_chapter
                        }), !downloaded && !downloading) { vm.downloadChapters(session.manga, listOf(activeChapter)); sheet = "" }
                        ReaderMenuRow(Icons.Default.Collections, uiText(R.string.fuyu_chapter_pages)) { autoScroll = false; sheet = "gallery" }
                        val viewport = eraseViewports.current(session.pageIndex(activeChapter.id, state.pageIndex),
                            state.mode == MangaReaderMode.WEBTOON)
                        val ready = viewport?.takeIf { readyPages.isNotEmpty() }?.let { session.readyPage(it.index) }
                        ReaderMenuRow(Icons.Default.VisibilityOff, uiText(R.string.reader_hide_fragment), ready != null) {
                            val target = viewport
                            val page = ready
                            val key = target?.let { readerPageIdentity(session, it.index) }
                            if (target != null && page != null && key != null && page.file.isFile) {
                                autoScroll = false
                                eraseRequest = EraseRequest(page.file, page.width, page.height, key, session.manga.title, target.window)
                                sheet = ""
                            }
                        }
                        ReaderMenuRow(Icons.Default.SaveAlt, uiText(R.string.kt_save_page), !saving) { requestSave(); sheet = "" }
                        ReaderMenuRow(Icons.Default.Share, uiText(R.string.fuyu_share_image), !saving) { sharePage(); sheet = "" }
                        ReaderMenuRow(Icons.Default.Timer, uiText(R.string.reader_auto_scroll)) { autoScroll = !autoScroll; controls = false; sheet = "" }
                        ReaderMenuRow(Icons.Default.NavigateNext, uiText(R.string.kt_go_page)) { sheet = "seek" }
                        ReaderMenuRow(Icons.Default.Settings, uiText(R.string.manga_reader_settings)) {
                            sheet = ""
                            onReaderSettings()
                        }
                    }
                    "seek" -> {
                        ReaderMenuRow(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.kt_go_page)) { sheet = "settings" }
                        var target by remember(session) { mutableFloatStateOf(state.pageIndex.toFloat()) }
                        Text(uiText(R.string.manga_page_count, target.toInt() + 1, chapterPageCount), Modifier.padding(16.dp))
                        Slider(target, { target = it }, valueRange = 0f..(chapterPageCount - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier.padding(horizontal = 16.dp))
                        TextButton(onClick = {
                            session.pageIndex(activeChapter.id, target.toInt().coerceIn(0, chapterPageCount - 1))
                                ?.let(::seekPage)
                            sheet = ""
                        },
                            modifier = Modifier.padding(16.dp)) { Text(uiText(R.string.action_apply)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderModeSelector(mode: MangaReaderMode, onSelect: (MangaReaderMode) -> Unit) {
    val icons = listOf(Icons.Default.MenuBook, Icons.Default.SwapHoriz, Icons.Default.ViewStream, Icons.Default.ViewStream,
        Icons.Default.MenuBook, Icons.Default.SwapHoriz)
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        MangaReaderMode.entries.forEachIndexed { index, item ->
            val selected = mode == item
            Surface(modifier = Modifier.width(110.dp).clickable { onSelect(item) },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(
                    topStart = if (index == 0) 24.dp else 4.dp, bottomStart = if (index == 0) 24.dp else 4.dp,
                    topEnd = if (index == MangaReaderMode.entries.lastIndex) 24.dp else 4.dp, bottomEnd = if (index == MangaReaderMode.entries.lastIndex) 24.dp else 4.dp),
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.heightIn(min = 70.dp).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(icons[index], null, Modifier.size(22.dp))
                    Text(modeLabel(item), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun ReaderSlider(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Text(uiText(label) + " · " + if (range.endInclusive > 10) value.roundToInt().toString() else "%.1f".format(java.util.Locale.ROOT, value),
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
    Slider(value.coerceIn(range), change, valueRange = range, modifier = Modifier.padding(horizontal = 16.dp))
}

private fun readerColorFilter(display: ReaderDisplay): ColorFilter? =
    if (display.brightness == 0f && display.contrast == 1f && display.saturation == 1f && !display.inverted) null
    else ColorFilter.colorMatrix(ColorMatrix(readerColorMatrix(display)))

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
private fun DoublePagedReader(
    session: MangaReaderSession, chapterId: Long, initial: Int, reverse: Boolean,
    eraseViewports: ReaderEraseViewports, crop: Boolean, display: ReaderDisplay,
    onPage: (Int) -> Unit, onTap: (Float, Float) -> Unit, onOpenWeb: (String) -> Unit,
    seek: ReaderSeek?, onStop: () -> Unit, onScrolling: (Boolean) -> Unit, onZoom: (Boolean) -> Unit,
) {
    val ready by session.ready.collectAsStateWithLifecycle()
    val count = session.chapterPageCount(chapterId)
    val wide = remember(ready, count, chapterId) {
        (0 until count).filter { index ->
            val ref = session.pageIndex(chapterId, index)?.let(session::pageAt)
            ref != null && (ready[ref.chapter.id to ref.page.id]?.aspectRatio ?: 0f) > 1f
        }.toSet()
    }
    val spreads = remember(count, wide) { readerSpreads(count, wide) }
    if (spreads.isEmpty()) return
    var anchor by remember(session, chapterId) { mutableIntStateOf(initial.coerceIn(0, count - 1)) }
    val pager = rememberPagerState(initialPage = spreadIndex(spreads, anchor), pageCount = { spreads.size })
    LaunchedEffect(pager) { snapshotFlow { pager.isScrollInProgress }.distinctUntilChanged().collect(onScrolling) }
    LaunchedEffect(spreads, pager) {
        pager.scrollToPage(spreadIndex(spreads, anchor))
        var previous = pager.currentPage
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { spread ->
            if (spread != previous) {
                anchor = spreads[spread].first()
                session.pageIndex(chapterId, anchor)?.let(onPage)
                previous = spread
            }
        }
    }
    LaunchedEffect(seek, spreads) {
        val ref = seek?.index?.let(session::pageAt)?.takeIf { it.chapter.id == chapterId } ?: return@LaunchedEffect
        anchor = ref.chapterIndex
        pager.scrollToPage(spreadIndex(spreads, anchor))
        session.pageIndex(chapterId, anchor)?.let(onPage)
    }
    LaunchedEffect(pager.currentPage, spreads) {
        val indices = spreads.getOrNull(pager.currentPage).orEmpty().mapNotNull { session.pageIndex(chapterId, it) }
        session.setVisible(indices)
        indices.lastOrNull()?.let { session.preload(it) }
    }
    HorizontalPager(state = pager, reverseLayout = reverse, pageSpacing = display.gap.dp,
        modifier = Modifier.fillMaxSize(), key = { spreads[it].joinToString(",") }) { spread ->
        val pages = if (reverse) spreads[spread].asReversed() else spreads[spread]
        val zoomed = remember(spread, spreads) { mutableStateMapOf<Int, Boolean>() }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(display.gap.dp)) {
            pages.forEachIndexed { column, page ->
                val global = session.pageIndex(chapterId, page)
                Box(Modifier.weight(1f).fillMaxSize()) {
                    if (global != null) key(global) {
                        MangaPageView(session, global, crop, display, continuous = false,
                            onTap = { x, y -> onTap((column + x) / pages.size, y) }, onOpenWeb = onOpenWeb,
                            eraseViewports = eraseViewports, onStop = onStop,
                            onZoom = { zoomed[page] = it; onZoom(zoomed.values.any { value -> value }) })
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
    chapterId: Long,
    initial: Int,
    mode: MangaReaderMode,
    eraseViewports: ReaderEraseViewports,
    crop: Boolean,
    display: ReaderDisplay,
    onPage: (Int) -> Unit,
    onTap: (Float, Float) -> Unit,
    onOpenWeb: (String) -> Unit,
    seek: ReaderSeek?,
    onStop: () -> Unit, onScrolling: (Boolean) -> Unit, onZoom: (Boolean) -> Unit,
) {
    val pageCount = session.chapterPageCount(chapterId).coerceAtLeast(1)
    val pager = rememberPagerState(initialPage = initial.coerceIn(0, pageCount - 1), pageCount = { pageCount })
    LaunchedEffect(pager) { snapshotFlow { pager.isScrollInProgress }.distinctUntilChanged().collect(onScrolling) }
    LaunchedEffect(seek, pageCount) {
        seek?.index?.let(session::pageAt)?.takeIf { it.chapter.id == chapterId }
            ?.let { pager.scrollToPage(it.chapterIndex) }
    }
    LaunchedEffect(session, pager) {
        snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { index ->
            session.pageIndex(chapterId, index)?.let { session.setVisible(listOf(it)) }
        }
    }
    LaunchedEffect(session, pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { index ->
            session.pageIndex(chapterId, index)?.let(onPage)
        }
    }
    LaunchedEffect(session, pager.currentPage) {
        session.pageIndex(chapterId, pager.currentPage)?.let { session.preload(it) }
    }
    if (mode == MangaReaderMode.VERTICAL) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), pageSpacing = display.gap.dp, key = { index ->
            session.pageIndex(chapterId, index)?.let(session::pageKey) ?: "$chapterId:$index"
        }) { index ->
            val globalIndex = session.pageIndex(chapterId, index)
            if (globalIndex != null) {
                MangaPageView(session, globalIndex, crop, display, continuous = false, onTap, onOpenWeb,
                    eraseViewports = eraseViewports, onStop = onStop, onZoom = onZoom)
            }
        }
    } else {
        HorizontalPager(state = pager, reverseLayout = mode == MangaReaderMode.RTL, pageSpacing = display.gap.dp,
            modifier = Modifier.fillMaxSize(), key = { index ->
                session.pageIndex(chapterId, index)?.let(session::pageKey) ?: "$chapterId:$index"
            }) { index ->
            val globalIndex = session.pageIndex(chapterId, index)
            if (globalIndex != null) {
                MangaPageView(session, globalIndex, crop, display, continuous = false, onTap, onOpenWeb,
                    eraseViewports = eraseViewports, onStop = onStop, onZoom = onZoom)
            }
        }
    }
}

@Composable
private fun WebtoonReader(
    session: MangaReaderSession,
    initialChapterId: Long,
    initial: Int,
    initialOffset: Float,
    crop: Boolean,
    display: ReaderDisplay,
    onPage: (Int) -> Unit,
    onOffset: (Int, Float) -> Unit,
    onComplete: (Long) -> Unit,
    onTap: (Float, Float) -> Unit,
    onOpenWeb: (String) -> Unit,
    seek: ReaderSeek?,
    autoScroll: Boolean,
    speed: Float,
    onStop: () -> Unit,
    eraseViewports: ReaderEraseViewports, paceRate: Double?,
    onManualScroll: (Float, Float, Float, Long) -> Unit,
    onScrolling: (Boolean) -> Unit, onZoom: (Boolean) -> Unit,
    onProgress: (Float) -> Unit,
    onNeedAdjacent: (Int, Int) -> Unit,
    manualBoundary: Boolean = false, onBoundary: (Int) -> Unit = {},
) {
    val content by session.content.collectAsStateWithLifecycle()
    val pageCount = content.pages.size
    val initialIndex = session.pageIndex(initialChapterId, initial) ?: initial.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    var restored by remember(session) { mutableStateOf(initialOffset <= 0f) }
    var readyIndex by remember(session) { mutableIntStateOf(-1) }
    var zoom by remember(session) { mutableFloatStateOf(1f) }
    var left by remember(session) { mutableFloatStateOf(0f) }
    val coordinates = remember(session) { mutableStateMapOf<Int, ReaderPageCoordinates>() }
    val lastPoint = remember(session) { arrayOfNulls<Pair<Int, Float>>(1) }
    val orientation = androidx.compose.ui.platform.LocalConfiguration.current.orientation
    val beforeRotation = remember(orientation, session) { lastPoint[0] }
    LaunchedEffect(orientation, session) {
        val anchor = beforeRotation ?: return@LaunchedEffect
        if (!restored || anchor.first !in 0 until pageCount) return@LaunchedEffect
        list.scrollToItem(anchor.first)
        val geometry = snapshotFlow { coordinates[anchor.first] to
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == anchor.first }?.size }
            .first { it.first != null && (it.second ?: 0) > 0 }
        val size = geometry.second ?: return@LaunchedEffect
        val fraction = geometry.first?.displayFraction(anchor.second) ?: return@LaunchedEffect
        list.scrollToItem(anchor.first, (size * fraction).toInt().coerceIn(0, (size - 1).coerceAtLeast(0)))
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(zoom) { onZoom(zoom > 1f) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onZoom(false); onScrolling(false) } }
    LaunchedEffect(list, autoScroll) {
        snapshotFlow { list.isScrollInProgress && !autoScroll }.distinctUntilChanged().collect(onScrolling)
    }
    LaunchedEffect(seek, pageCount) {
        seek?.index?.takeIf { it in 0 until pageCount }?.let { list.scrollToItem(it) }
    }
    LaunchedEffect(session, list, readyIndex, initialOffset, coordinates[initialIndex]) {
        if (!restored && readyIndex == initialIndex) {
            val size = snapshotFlow { list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == initialIndex }?.size ?: 0 }
                .first { it > 0 }
            val fraction = coordinates[initialIndex]?.displayFraction(initialOffset) ?: initialOffset
            list.scrollToItem(initialIndex, (size * fraction).toInt().coerceIn(0, (size - 1).coerceAtLeast(0)))
            restored = true
        }
    }
    LaunchedEffect(session, list, pageCount) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged().collect { indices ->
            session.setVisible(indices)
            val first = indices.firstOrNull()
            val last = indices.lastOrNull()
            if (first != null && first <= 1) onNeedAdjacent(first, -1)
            if (last != null && last >= pageCount - 3) onNeedAdjacent(last, 1)
        }
    }
    LaunchedEffect(session, list, restored) {
        if (restored) snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { onPage(it) }
    }
    LaunchedEffect(session, list, restored) {
        if (restored) snapshotFlow {
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
            if (item == null || item.size <= 0) null else item.index to
                (list.firstVisibleItemScrollOffset.toFloat() / item.size).coerceIn(0f, 1f)
        }.distinctUntilChanged().collect { point -> point?.let {
            val source = coordinates[it.first]?.sourceFraction(it.second) ?: it.second
            lastPoint[0] = it.first to source
            onOffset(it.first, source)
        } }
    }
    LaunchedEffect(session, list, pageCount, restored) {
        if (restored) snapshotFlow {
            list.layoutInfo.visibleItemsInfo.filter { it.offset + it.size <= list.layoutInfo.viewportEndOffset }
                .mapNotNull { session.pageAt(it.index) }
                .filter { it.chapterIndex == session.chapterPageCount(it.chapter.id) - 1 }.map { it.chapter.id }
        }.distinctUntilChanged().collect { it.forEach(onComplete) }
    }
    LaunchedEffect(session, list) {
        snapshotFlow {
            val index = list.firstVisibleItemIndex
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            val fraction = if (item != null && item.size > 0) (-item.offset.toFloat() / item.size).coerceIn(0f, 1f) else 0f
            val page = session.pageAt(index) ?: return@snapshotFlow 0f
            val count = session.chapterPageCount(page.chapter.id).coerceAtLeast(1)
            val sourceFraction = coordinates[index]?.sourceFraction(fraction) ?: fraction
            ((page.chapterIndex + sourceFraction) / count).coerceIn(0f, 1f)
        }.distinctUntilChanged().collect(onProgress)
    }
    LaunchedEffect(session, list.firstVisibleItemIndex, pageCount) { session.preload(list.firstVisibleItemIndex) }
    var pull by remember(session) { mutableFloatStateOf(0f) }
    val boundaryDensity = LocalDensity.current
    val threshold = with(boundaryDensity) { 96.dp.toPx() }
    val currentBoundary by rememberUpdatedState(onBoundary)
    val boundaryConnection = remember(list, manualBoundary, autoScroll, zoom, threshold) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            private var triggered = false
            override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                if (!manualBoundary || autoScroll || zoom != 1f || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return Offset.Zero
                val atEnd = !list.canScrollForward && available.y < 0
                val atStart = !list.canScrollBackward && available.y > 0
                if (atEnd || atStart) {
                    if (!triggered) {
                        pull = (pull + available.y).coerceIn(-threshold, threshold)
                        if (kotlin.math.abs(pull) >= threshold) {
                            triggered = true
                            currentBoundary(if (pull < 0) 1 else -1)
                        }
                    }
                    return Offset(0f, available.y)
                }
                pull = 0f
                return Offset.Zero
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                pull = 0f
                triggered = false
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().then(
        if (manualBoundary) Modifier.nestedScroll(boundaryConnection) else Modifier
    )) {
        val density = LocalDensity.current
        val viewportWidth = maxWidth
        val width = with(density) { viewportWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        val actualSpeed = paceRate?.let { AutoscrollPace.webtoonVelocity(it, width.toInt(), 10f, 300f) } ?: speed
        LaunchedEffect(autoScroll, session, actualSpeed) {
            if (autoScroll) {
                val math = AutoscrollFrameMath().apply { velocity = actualSpeed }
                var previous = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val delta = math.step(now - previous, true); previous = now
                    if (delta > 0 && list.scrollBy(delta.toFloat()) == 0f && !list.canScrollForward) {
                        val oldCount = session.pageCount
                        onNeedAdjacent((oldCount - 1).coerceAtLeast(0), 1)
                        kotlinx.coroutines.delay(750)
                        if (session.pageCount == oldCount) { onStop(); break }
                    }
                }
            }
        }
        LaunchedEffect(list, autoScroll, zoom, width, height) {
            var previous: Triple<Int, Int, Int>? = null
            snapshotFlow {
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
                if (item == null) null else Triple(item.index, list.firstVisibleItemScrollOffset, item.size)
            }.collect { point ->
                val old = previous
                if (point != null && old != null && !autoScroll && zoom == 1f && list.isScrollInProgress) {
                    val delta = when (point.first) {
                        old.first -> point.second - old.second
                        old.first + 1 -> old.third - old.second + point.second
                        old.first - 1 -> -(point.third - point.second + old.second)
                        else -> 0
                    }
                    session.pageAt(point.first)?.let { onManualScroll(delta.toFloat(), width, height, it.chapter.id) }
                }
                previous = point
            }
        }
        fun pageAt(center: Offset) = list.layoutInfo.visibleItemsInfo.minByOrNull {
            when {
                center.y < it.offset -> it.offset - center.y
                center.y >= it.offset + it.size -> center.y - it.offset - it.size
                else -> 0f
            }
        }
        fun transform(center: Offset, pan: Offset, factor: Float) {
            val anchor = pageAt(center) ?: return
            val previous = zoom
            val next = (previous * factor).coerceIn(1f, display.maxZoom)
            val actual = next / previous
            if (anchor.size > 0 && (actual != 1f || pan.y != 0f)) {
                val target = zoomAnchorOffset(anchor.size, actual, anchor.offset, center.y, pan.y)
                list.requestScrollToItem(anchor.index, if (anchor.index == 0) target.coerceAtLeast(0) else target)
            }
            left = if (next == 1f) 0f else
                (center.x - (center.x - left) * actual + pan.x).coerceIn(-width * (next - 1f), 0f)
            zoom = next
        }
        val gesture = Modifier.fillMaxSize().readerGestures(
            canPan = { zoom > 1f }, horizontalOnly = true, onTouch = onStop,
            onTransform = ::transform,
            onTap = { p -> if (width > 0 && height > 0) onTap(p.x / width, p.y / height) },
        )
        DisposableEffect(eraseViewports, list, width, height) {
            val resolve = {
                val info = list.layoutInfo
                val visible = info.visibleItemsInfo.map { VisibleReaderPage(it.index, it.offset, it.size) }
                val item = centerReaderPage(visible, info.viewportStartOffset, info.viewportEndOffset)
                val geometry = item?.let { coordinates[it.index] }
                if (item == null || geometry == null || width <= 0f || item.size <= 0 || zoom <= 0f) null
                else {
                    val x0 = (-left / (width * zoom)).coerceIn(0f, 1f)
                    val x1 = ((width - left) / (width * zoom)).coerceIn(0f, 1f)
                    val y0 = ( (info.viewportStartOffset - item.offset).toFloat() / item.size).coerceIn(0f, 1f)
                    val y1 = ( (info.viewportEndOffset - item.offset).toFloat() / item.size).coerceIn(0f, 1f)
                    geometry.sourceWindow(x0, y0, x1, y1)?.let { ReaderEraseViewport(item.index, it) }
                }
            }
            eraseViewports.webtoon = resolve
            onDispose { if (eraseViewports.webtoon === resolve) eraseViewports.webtoon = null }
        }
        Box(gesture) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(display.gap.dp)) {
                items(pageCount, key = { index -> session.pageKey(index) ?: "webtoon:$index" }) { index ->
                    MangaPageView(session, index, crop, display, continuous = true, onTap, onOpenWeb,
                        continuousZoom = zoom, continuousLeft = left,
                        onCoordinates = { coordinates[index] = it; if (index == initialIndex) readyIndex = index },
                        onGeometryReady = { if (index == initialIndex && index in coordinates) readyIndex = index },
                        onGeometryUnavailable = { if (index == initialIndex) restored = true })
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
    display: ReaderDisplay,
    continuous: Boolean,
    onTap: (Float, Float) -> Unit,
    onOpenWeb: (String) -> Unit,
    continuousZoom: Float = 1f,
    continuousLeft: Float = 0f,
    eraseViewports: ReaderEraseViewports? = null,
    onGeometryReady: () -> Unit = {},
    onCoordinates: (ReaderPageCoordinates) -> Unit = {},
    onGeometryUnavailable: () -> Unit = {},
    onStop: () -> Unit = {}, onZoom: (Boolean) -> Unit = {},
) {
    val visiblePages by session.visiblePages.collectAsStateWithLifecycle()
    val ref = session.pageAt(index)
    val inViewport = !continuous || (ref != null && (ref.chapter.id to ref.page.id) in visiblePages)
    val pageNumber = (ref?.chapterIndex ?: index) + 1
    var cached by remember(session, index) { mutableStateOf<CachedMangaPage?>(null) }
    var error by remember(session, index) { mutableStateOf<Throwable?>(null) }
    var attempt by remember(session, index) { mutableIntStateOf(0) }
    var ratio by remember(session, index) { mutableFloatStateOf(0.7f) }
    var geometryReady by remember(session, index, attempt) { mutableStateOf(false) }
    LaunchedEffect(error) { if (error != null) onGeometryUnavailable() }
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
    val frame = if (continuous) Modifier.fillMaxWidth().aspectRatio(mangaWebtoonFrameRatio(ratio) / continuousZoom)
        else Modifier.fillMaxSize()
    val measured = if (continuous && geometryReady) Modifier.onGloballyPositioned { onGeometryReady() } else Modifier
    Box(frame.then(measured).then(if (continuous) Modifier.testTag("webtoon-page-$index") else Modifier)
        .background(Color.Black), contentAlignment = Alignment.Center) {
        val page = cached
        when {
            error != null -> MangaError(error!!, { attempt++ }, onOpenWeb)
            page == null -> CircularProgressIndicator()
            !inViewport -> Unit
            else -> {
                val context = LocalContext.current
                val store = remember(context) { HiddenImagesStore.get(context) }
                val records by store.records.collectAsStateWithLifecycle()
                val pageKey = readerPageIdentity(session, index)
                val scan by produceState<Pair<Boolean, PageMask?>>(false to null, page.file, pageKey, records) {
                    value = false to null
                    val result = if (pageKey != null && records.isNotEmpty()) try {
                        store.scan(page.file, page.width, page.height, pageKey, records)
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
                    value = true to result
                }
                val mask = scan.second
                val coordinates by produceState<ReaderPageCoordinates?>(null, page.file, crop, mask, scan.first) {
                    if (!scan.first) { value = null; return@produceState }
                    val area = withContext(Dispatchers.IO) { runCatching { tileBounds(page, crop) }.getOrNull() }
                    value = area?.takeIf { it.width() > 0 && it.height() > 0 }?.let {
                        ReaderPageCoordinates(mask ?: PageMask(page.width, page.height, emptyList(), emptyList()),
                            it.top, it.bottom, it.left, it.right)
                    }
                }
                val callback by rememberUpdatedState(onCoordinates)
                LaunchedEffect(coordinates, continuous) { if (continuous) coordinates?.let(callback) }
                var maskFailed by remember(page.file, records) { mutableStateOf(false) }
                var animated by remember(page.file) { mutableStateOf(false) }
                if (continuous && !crop) LaunchedEffect(page) { geometryReady = true }
                val opaqueJpeg by produceState(false, page.file, display.economy) {
                    value = if (!display.economy) false else withContext(Dispatchers.IO) {
                        runCatching { page.file.inputStream().use { it.read() == 0xff && it.read() == 0xd8 } }.getOrDefault(false)
                    }
                }
                var useTiles by remember(page.file, crop, attempt, opaqueJpeg) {
                    mutableStateOf(opaqueJpeg || (page.height > 4096 && page.height > page.width * 2L))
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
                    val actualRatio = coordinates?.let {
                        val h = it.mask.toVisible(it.bottom) - it.mask.toVisible(it.top)
                        if (h > 0) (it.right - it.left).toFloat() / h else null
                    }
                    val ratioNow = mangaWebtoonFrameRatio(if (!continuous) actualRatio ?: ratio else ratio)
                    val fitWidth = minOf(width, height * ratioNow)
                    val fitHeight = if (ratioNow > 0) fitWidth / ratioNow else height
                    val baseScale = if (display.fit == ReaderFit.WIDTH && fitWidth > 0f) maxOf(1f, width / fitWidth) else 1f
                    val filter = remember(display) { readerColorFilter(display) }
                    if (!continuous && eraseViewports != null) {
                        DisposableEffect(eraseViewports, index, coordinates, width, height, fitWidth, fitHeight, baseScale) {
                            val resolve = {
                                val w = fitWidth * baseScale * zoom
                                val h = fitHeight * baseScale * zoom
                                if (w <= 0f || h <= 0f) null else {
                                    val x = (width - w) / 2f + offset.x
                                    val y = (height - h) / 2f + offset.y
                                    coordinates?.sourceWindow(-x / w, -y / h, (width - x) / w, (height - y) / h)
                                }
                            }
                            eraseViewports.pages[index] = resolve
                            onDispose { if (eraseViewports.pages[index] === resolve) eraseViewports.pages.remove(index) }
                        }
                    }
                    if (!continuous) {
                        LaunchedEffect(zoom) { onZoom(zoom > 1f) }
                        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onZoom(false) } }
                    }
                    fun transform(center: Offset, pan: Offset, factor: Float) {
                        val next = (zoom * factor).coerceIn(1f, display.maxZoom)
                        val point = center - Offset(width / 2f, height / 2f)
                        val moved = (offset - point) * (next / zoom) + point + pan
                        val maxX = ((fitWidth * baseScale * next - width) / 2f).coerceAtLeast(0f)
                        val maxY = ((fitHeight * baseScale * next - height) / 2f).coerceAtLeast(0f)
                        zoom = next
                        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                    }
                    val gestures = if (continuous) Modifier else Modifier.readerGestures(
                        canPan = { zoom > 1f }, horizontalOnly = false, onTouch = onStop, onTransform = ::transform,
                        onTap = { p -> if (width > 0 && height > 0) onTap(p.x / width, p.y / height) },
                    )
                    val imageModifier = if (continuous) {
                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                            .width(maxWidth * continuousZoom).fillMaxHeight()
                            .offset { IntOffset(continuousLeft.roundToInt(), 0) }
                    } else Modifier.fillMaxSize().then(gestures).graphicsLayer {
                        scaleX = zoom * baseScale; scaleY = zoom * baseScale
                        translationX = offset.x; translationY = offset.y
                    }
                    val appliedMask = mask?.takeUnless { maskFailed }
                    if (appliedMask != null) {
                        MangaMaskedImage(page.file, page.width, page.height, appliedMask, crop, imageModifier, continuous, filter,
                            onRatio = { ratio = it; geometryReady = true }, onFailure = { maskFailed = true })
                    } else {
                        ReaderAnimatedImage(page.file, imageModifier, display) { animated = it }
                        if (animated) {
                            if (continuous) LaunchedEffect(page) { geometryReady = true; ratio = page.aspectRatio }
                        } else if (useTiles) {
                        MangaTiledImage(page, continuous, crop, imageModifier, uiText(R.string.manga_page_number, pageNumber),
                            onRatio = { ratio = it; geometryReady = true }, onFailure = { useTiles = false }, colorFilter = filter,
                            economy = opaqueJpeg)
                    } else {
                        AsyncImage(
                            model = request,
                            contentDescription = uiText(R.string.manga_page_number, pageNumber),
                            contentScale = ContentScale.Fit, colorFilter = filter,
                            onSuccess = { success ->
                                if (continuous && crop) {
                                    val image = success.result.image
                                    if (image.width > 0 && image.height > 0) {
                                        ratio = image.width.toFloat() / image.height
                                        geometryReady = true
                                    }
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
}

internal fun modeLabel(mode: MangaReaderMode): String = uiText(when (mode) {
    MangaReaderMode.LTR -> R.string.manga_mode_ltr
    MangaReaderMode.RTL -> R.string.manga_mode_rtl
    MangaReaderMode.VERTICAL -> R.string.manga_mode_vertical
    MangaReaderMode.WEBTOON -> R.string.manga_mode_webtoon
    MangaReaderMode.DOUBLE_LTR -> R.string.reader_double_ltr
    MangaReaderMode.DOUBLE_RTL -> R.string.reader_double_rtl
})
