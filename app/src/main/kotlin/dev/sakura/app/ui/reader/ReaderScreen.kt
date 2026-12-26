package dev.sakura.app.ui.reader

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import dev.sakura.app.ui.ApplyDialogSystemBars
import dev.sakura.app.ui.SakuraAlertDialog
import dev.sakura.app.ui.translation.TranslationStatus
import dev.sakura.app.ui.translation.TranslationSheet
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Translate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import okhttp3.OkHttpClient
import dev.sakura.app.ui.ErrorBox
import dev.sakura.app.ui.ImageViewer
import dev.sakura.app.ui.settings.rememberReaderFont
import dev.sakura.app.ui.originalImageModel
import dev.sakura.app.ui.originalImageRequest
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, FlowPreview::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    onBack: () -> Unit,
    onOpenChapter: (String) -> Unit,
    onWeb: (String) -> Unit,
    onSettings: () -> Unit,
    onChallenge: () -> Unit,
    vm: ReaderViewModel = koinViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val fontSize by vm.prefs.fontSize.collectAsStateWithLifecycle()
    val lineSpacing by vm.prefs.lineSpacing.collectAsStateWithLifecycle()
    val paragraphGap by vm.prefs.paragraphGap.collectAsStateWithLifecycle()
    val margin by vm.prefs.margin.collectAsStateWithLifecycle()
    val align by vm.prefs.align.collectAsStateWithLifecycle()
    val indent by vm.prefs.indent.collectAsStateWithLifecycle()
    val bold by vm.prefs.bold.collectAsStateWithLifecycle()
    val italic by vm.prefs.italic.collectAsStateWithLifecycle()
    val shadow by vm.prefs.shadow.collectAsStateWithLifecycle()
    val letterSpacing by vm.prefs.letterSpacing.collectAsStateWithLifecycle()
    val fontWeight by vm.prefs.fontWeight.collectAsStateWithLifecycle()
    val volumeScroll by vm.prefs.volumeScroll.collectAsStateWithLifecycle()
    val keepAwake by vm.prefs.keepAwake.collectAsStateWithLifecycle()
    val lockOrientation by vm.prefs.lockOrientation.collectAsStateWithLifecycle()
    val readerBrightness by vm.prefs.readerBrightness.collectAsStateWithLifecycle()
    val customTapZones by vm.prefs.customTapZones.collectAsStateWithLifecycle()
    val tapLayout by vm.prefs.tapLayout.collectAsStateWithLifecycle()
    val preloadNext by vm.prefs.preloadNext.collectAsStateWithLifecycle()
    val pagedReader by vm.prefs.pagedReader.collectAsStateWithLifecycle()
    val textStyle = remember(lineSpacing, paragraphGap, align, indent, bold, italic, shadow, letterSpacing, fontWeight) {
        ReaderTextStyle(lineSpacing, paragraphGap, align, indent, bold, italic, shadow, letterSpacing, fontWeight)
    }
    val fontId by vm.prefs.fontId.collectAsStateWithLifecycle()
    val textColor by vm.prefs.textColor.collectAsStateWithLifecycle()
    val bgColor by vm.prefs.bgColor.collectAsStateWithLifecycle()
    val webReader by vm.prefs.webReader.collectAsStateWithLifecycle()
    val enhancedNative by vm.prefs.enhancedNative.collectAsStateWithLifecycle()
    val chapterCss by vm.prefs.chapterCss.collectAsStateWithLifecycle()
    val chapterJs by vm.prefs.chapterJs.collectAsStateWithLifecycle()
    val useWeb = pagedReader || webReader || chapterCss.isNotBlank() || chapterJs.isNotBlank() || (enhancedNative && s.needsWebView)
    var showSettings by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(false) }
    var showAutoDialog by remember { mutableStateOf(false) }
    var showTranslate by remember { mutableStateOf(false) }
    // Глава открывается с уже скрытым интерфейсом; нажатие по тексту показывает панели.
    var uiVisible by rememberSaveable { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<Any?>(null) }

    // Режим «интерфейс скрыт»: убираем и панели читалки, и системную строку состояния.
    val view = LocalView.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val activity = view.context.findActivity()
    DisposableEffect(activity, keepAwake, readerBrightness, lockOrientation) {
        val window = activity?.window
        val oldBrightness = window?.attributes?.screenBrightness
        val oldKeepAwake = window?.let { it.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 } ?: false
        val oldOrientation = activity?.requestedOrientation
        if (keepAwake) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (readerBrightness >= 0f && window != null) window.attributes = window.attributes.apply { screenBrightness = readerBrightness.coerceIn(0.01f, 1f) }
        if (lockOrientation && activity != null) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose {
            if (window != null) {
                if (!oldKeepAwake) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (oldBrightness != null) window.attributes = window.attributes.apply { screenBrightness = oldBrightness }
            }
            if (lockOrientation && oldOrientation != null) activity?.requestedOrientation = oldOrientation
        }
    }
    var showFind by remember { mutableStateOf(false) }
    var showSpeech by remember { mutableStateOf(false) }
    val canCount = !s.loading && s.error == null && !showSettings && !showChapters && !showTranslate && !showAutoDialog && !showFind && !showSpeech && viewer == null
    DisposableEffect(owner, canCount, vm) {
        val power = view.context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        var last = 0L
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        fun tick() {
            val now = android.os.SystemClock.elapsedRealtime()
            val active = canCount && owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && power.isInteractive
            if (active && last != 0L) vm.recordReadingTime((now - last).coerceAtMost(15_000L))
            last = if (active) now else 0L
        }
        val timer = object : Runnable { override fun run() { tick(); handler.postDelayed(this, 10_000L) } }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) { last = 0L; tick() }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                if (last != 0L) vm.recordReadingTime((android.os.SystemClock.elapsedRealtime() - last).coerceIn(0L, 15_000L))
                last = 0L
            }
        }
        owner.lifecycle.addObserver(observer)
        tick(); handler.postDelayed(timer, 10_000L)
        onDispose {
            handler.removeCallbacks(timer)
            if (last != 0L && power.isInteractive) vm.recordReadingTime((android.os.SystemClock.elapsedRealtime() - last).coerceIn(0L, 15_000L))
            owner.lifecycle.removeObserver(observer)
        }
    }
    // Пока глава грузится или произошла ошибка, системные панели остаются на месте.
    val barsShown = uiVisible || showTranslate || s.loading || s.error != null
    androidx.activity.compose.BackHandler(enabled = showTranslate) { showTranslate = false }
    DisposableEffect(barsShown) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (barsShown) {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = view.context.findActivity()?.window
            window?.let { WindowCompat.getInsetsController(it, view).show(WindowInsetsCompat.Type.systemBars()) }
        }
    }

    val readerSnackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.toasts.collect { readerSnackbar.showSnackbar(it, duration = SnackbarDuration.Long) } }

    val err = s.error
    if (s.loading || err != null) {
        Scaffold(
            snackbarHost = { dev.sakura.app.ui.SakuraSnackbarHost(readerSnackbar) },
            topBar = {
                TopAppBar(
                    title = {},
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } },
                )
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (err != null) ErrorBox(err, onRetry = vm::load, onChallenge = onChallenge) else CircularProgressIndicator()
            }
        }
        return
    }

    val listState = rememberLazyListState()
    val webCtx = LocalContext.current
    val http: OkHttpClient = koinInject()
    val imageHttp = remember(http) { dev.sakura.app.data.SourceImages.configure(http.newBuilder()).build() }
    val webView = remember(useWeb, vm) { if (useWeb) ChapterWebView(webCtx) else null }
    val initialWebProgress = remember(webView) { if (webView != null) vm.restoreWebProgress() else 0f }
    var webProgress by remember(webView) { mutableStateOf(initialWebProgress) }
    var webAtEnd by remember(webView) { mutableStateOf(false) }
    var webReady by remember(webView) { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    LaunchedEffect(webView, webReady) {
        if (webView == null || !webReady) return@LaunchedEffect
        snapshotFlow { webProgress to webAtEnd }.debounce(800).collect { (p, end) -> vm.saveWebProgress(p, end) }
    }
    DisposableEffect(webView) {
        onDispose {
            if (webView != null) {
                if (webReady) vm.saveWebProgress(webProgress, webAtEnd)
                webView.onProgress = { _, _ -> }
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    // Автолистание: плавно прокручиваем список со скоростью из настроек (dp в секунду) до конца главы.
    val pxPerDp = LocalDensity.current.density
    LaunchedEffect(autoScroll, webView, pagedReader) {
        if (pagedReader) { autoScroll = false; return@LaunchedEffect }
        if (!autoScroll) return@LaunchedEffect
        var last = withFrameNanos { it }
        var remainder = 0f
        while (true) {
            val now = withFrameNanos { it }
            val dt = (now - last) / 1_000_000_000f
            last = now
            val delta = vm.prefs.autoScrollSpeed.value * pxPerDp * dt
            if (webView != null) {
                remainder += delta
                val px = remainder.toInt()
                if (px > 0) {
                    remainder -= px
                    if (!webView.autoScrollBy(px)) { autoScroll = false; break }
                }
            } else {
                val consumed = listState.scrollBy(delta)
                if (consumed == 0f && !listState.canScrollForward) { autoScroll = false; break }
            }
        }
    }
    // Любое касание-перетаскивание пальцем останавливает автолистание.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) autoScroll = false }
    }
    val scope = rememberCoroutineScope()
    val displayedBlocks = (if (s.showTranslation) s.translated else null) ?: s.blocks
    val speech = remember(vm) { ReaderSpeech(webCtx.applicationContext) }
    DisposableEffect(speech, owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) speech.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); speech.close() }
    }
    LaunchedEffect(s.showTranslation) { speech.stop() }
    fun scrollPage(direction: Int) {
        autoScroll = false
        if (webView != null) { if (pagedReader) webView.turnPage(direction) else webView.autoScrollBy(direction * (webView.height * 0.85f).toInt()) }
        else scope.launch {
            val height = (listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset).coerceAtLeast(1)
            listState.scrollBy(direction * height * 0.85f)
        }
    }
    fun goNext() {
        val next = s.nextPath ?: return
        val short = if (webView != null) webView.isShortChapter() else restored &&
            listState.layoutInfo.visibleItemsInfo.isNotEmpty() && !listState.canScrollForward && !listState.canScrollBackward
        if (short) vm.markRead()
        onOpenChapter(next)
    }

    fun tapAt(x: Float, y: Float) {
        if (uiVisible) { uiVisible = false; return }
        if (!customTapZones) {
            if (pagedReader && x < 0.33f) scrollPage(-1)
            else if (pagedReader && x > 0.67f) scrollPage(1)
            else uiVisible = true
            return
        }
        val index = (y * 3).toInt().coerceIn(0, 2) * 3 + (x * 3).toInt().coerceIn(0, 2)
        when (tapLayout[index]) {
            0 -> uiVisible = !uiVisible
            1 -> scrollPage(-1)
            2 -> scrollPage(1)
            3 -> s.prevPath?.let(onOpenChapter)
            4 -> goNext()
        }
    }
    LaunchedEffect(preloadNext, s.nextPath) {
        if (preloadNext) s.nextPath?.let { vm.preload(it) } else vm.clearPreload()
    }
    val volumeHandler by androidx.compose.runtime.rememberUpdatedState<(Int) -> Boolean>({ direction ->
        if (!volumeScroll || showSettings || showChapters || showTranslate || showAutoDialog || showFind || showSpeech || viewer != null ||
            !owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) false
        else { scrollPage(direction); true }
    })
    DisposableEffect(activity, vm) {
        val main = activity as? dev.sakura.app.MainActivity
        val callback: (Int) -> Boolean = { direction -> volumeHandler(direction) }
        main?.readerVolumeScroll = callback
        onDispose { if (main != null && main.readerVolumeScroll === callback) main.readerVolumeScroll = null }
    }
    val tapHandler by androidx.compose.runtime.rememberUpdatedState<(Float, Float) -> Unit>({ x, y -> tapAt(x, y) })
    val pageHandler by androidx.compose.runtime.rememberUpdatedState<(Int) -> Unit>({ scrollPage(it) })
    var drag by remember { mutableStateOf<Float?>(null) }

    // Возвращаемся туда, где остановились в прошлый раз.
    LaunchedEffect(s.blocks, useWeb) {
        if (useWeb) { restored = false; return@LaunchedEffect }
        if (s.blocks.isNotEmpty()) {
            vm.restorePosition()?.let { p ->
                listState.scrollToItem(p.index.coerceIn(0, s.blocks.lastIndex), p.offset)
            }
            restored = true
        }
    }
    // Запоминаем место остановки (с задержкой, чтобы не писать на диск при каждом движении).
    LaunchedEffect(restored, useWeb) {
        if (!restored || useWeb) return@LaunchedEffect
        snapshotFlow {
            Triple(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, listState.canScrollForward)
        }.debounce(800).collect { (i, o, forward) -> vm.savePosition(i, o, atEnd = !forward) }
    }
    DisposableEffect(restored, useWeb) {
        onDispose {
            if (restored && !useWeb) vm.savePosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, !listState.canScrollForward)
        }
    }
    // Глава считается прочитанной, когда дошли до конца.
    LaunchedEffect(restored, useWeb) {
        if (!restored || useWeb) return@LaunchedEffect
        snapshotFlow { listState.canScrollBackward && !listState.canScrollForward }
            .filter { it }
            .first()
        vm.markRead()
    }

    val nativeProgress by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            when {
                total == 0 -> 0f
                !listState.canScrollForward -> 1f
                else -> {
                    val first = info.visibleItemsInfo.firstOrNull()
                    val part = if (first != null && first.size > 0) listState.firstVisibleItemScrollOffset.toFloat() / first.size else 0f
                    ((listState.firstVisibleItemIndex + part.coerceIn(0f, 1f)) / total).coerceIn(0f, 1f)
                }
            }
        }
    }

    val progress = if (useWeb) webProgress else nativeProgress
    val family = rememberReaderFont(fontId)
    val statusTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()

    val fg = textColor?.let { Color(it) } ?: MaterialTheme.colorScheme.onBackground
    val bg = bgColor?.let { Color(it) } ?: MaterialTheme.colorScheme.background
    val webContent by produceState<ChapterWebContent?>(null, useWeb, s.rawHtml, s.baseUrl, s.blocks, s.translated, s.showTranslation) {
        if (!useWeb) { value = null; return@produceState }
        val snapshot = s
        if (snapshot.translating != null) kotlinx.coroutines.delay(750)
        value = withContext(Dispatchers.Default) { prepareWebContent(snapshot) }
    }
    val webDocument = remember(useWeb, webContent, fontSize, fontId, margin, statusTop, textStyle, fg, bg, chapterCss, chapterJs, pagedReader) {
        webContent?.takeIf { useWeb }?.let { prepared ->
            buildWebDocument(s, fontSize, fontId, margin, statusTop.value, textStyle, fg, bg, chapterCss, chapterJs, pagedReader, prepared)
        }
    }

    // Surface задаёт цвет текста и значков по теме. Без него Compose рисует их чёрными по умолчанию.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = bgColor?.let { Color(it) } ?: MaterialTheme.colorScheme.background,
        contentColor = textColor?.let { Color(it) } ?: MaterialTheme.colorScheme.onBackground,
    ) {
    Box(Modifier.fillMaxSize()) {
        // Текст всегда на месте: панели лежат поверх и при показе/скрытии ничего не сдвигают.
        if (webView != null) {
            val doc = webDocument
            if (doc == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else ChapterWebReader(
                document = doc, localImages = s.localImages,
                imageHeaders = dev.sakura.app.data.SourceImages.headers(s.baseUrl, s.imageHeaders),
                http = imageHttp, initialProgress = initialWebProgress, view = webView,
                onProgress = { p, end ->
                    webProgress = p; webAtEnd = end; webReady = true
                    if (end) vm.markRead()
                },
                onTap = { x, y -> tapAt(x, y) }, onTouch = { autoScroll = false },
                paged = pagedReader, onPage = { direction -> scrollPage(direction) },
                onImage = { url ->
                    viewer = s.localImages[url]?.let { java.io.File(it) } ?: originalImageRequest(webCtx, url, s.baseUrl, s.imageHeaders)
                },
            )
        } else LazyColumn(
            state = listState,
            userScrollEnabled = !pagedReader,
            modifier = Modifier
                .fillMaxSize()
                .then(if (pagedReader) Modifier.pointerInput(Unit) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = { if (kotlin.math.abs(distance) > size.width * 0.12f) pageHandler(if (distance < 0) 1 else -1) },
                        onHorizontalDrag = { change, delta -> change.consume(); distance += delta },
                    )
                } else Modifier)
                .pointerInput(Unit) { detectTapGestures(onTap = { tapHandler(it.x / size.width.coerceAtLeast(1), it.y / size.height.coerceAtLeast(1)) }) },
            contentPadding = PaddingValues(start = margin.dp, end = margin.dp, top = statusTop, bottom = 0.dp),
        ) {
            itemsIndexed(displayedBlocks) { _, b ->
                BlockView(b, fontSize, family, textStyle, s.baseUrl, s.imageHeaders, s.localImages, onTap = { uiVisible = !uiVisible }) { viewer = it }
            }
        }

        AnimatedVisibility(
            visible = uiVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            TopAppBar(
                title = {
                    Column {
                        if (s.novelTitle.isNotEmpty()) {
                            Text(s.novelTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(s.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_173)) } },
                actions = { IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.MoreVert, uiText(R.string.ui_174)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        }

        if (speech.status != 0 && speech.status != 4 && !showTranslate) {
            Surface(modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (uiVisible) 76.dp else 12.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (speech.status == 3) speech.resume() else speech.pause() }, enabled = speech.status == 2 || speech.status == 3) {
                        Text(uiText(if (speech.status == 3) R.string.reader_speech_resume else if (speech.status == 1) R.string.reader_speech_wait else R.string.reader_speech_pause))
                    }
                    TextButton(onClick = speech::stop) { Text(uiText(R.string.reader_speech_stop)) }
                }
            }
        }
        if (speech.status == 4) {
            LaunchedEffect(speech.status) {
                speech.stop()
                readerSnackbar.showSnackbar(uiText(R.string.reader_speech_error), duration = SnackbarDuration.Long)
            }
        }
        if (autoScroll && !uiVisible && speech.status == 0) {
            FilledTonalButton(
                onClick = { autoScroll = false },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
            ) { Text(uiText(R.string.ui_175)) }
        }
        s.translating?.let { status ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 6.dp,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp),
            ) { Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
        }

        AnimatedVisibility(
            visible = uiVisible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            // Нижняя панель красится по теме приложения, а не по цвету текста читалки (иначе при своих цветах значки пропадут).
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .navigationBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { s.prevPath?.let(onOpenChapter) }, enabled = s.prevPath != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiText(R.string.ui_176))
                }
                Slider(
                    value = drag ?: progress,
                    onValueChange = { v ->
                        drag = v
                        if (webView != null) webView.seek(v)
                        else {
                            val total = listState.layoutInfo.totalItemsCount
                            if (total > 0) scope.launch { listState.scrollToItem((v * total).toInt().coerceIn(0, total - 1)) }
                        }
                    },
                    onValueChangeFinished = { drag = null },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::goNext, enabled = s.nextPath != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiText(R.string.ui_177))
                }
                IconButton(onClick = { showChapters = true }, enabled = s.chapters.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.List, uiText(R.string.ui_178))
                }
                if (!vm.isLocal) IconButton(onClick = { vm.openWeb(onWeb) }) { Icon(Icons.Default.Public, uiText(R.string.ui_179)) }
            }
            }
        }

        // Когда интерфейс скрыт, вместо системной строки состояния показываем свою панель (она обходит вырез камеры).
        if (!uiVisible) {
            val chapter = if (s.chapterNumber > 0) uiText(R.string.ui_180, s.chapterNumber, s.chapterTotal) else ""
            ReaderInfoBar(left = "$chapter${(progress * 100).toInt()}%", modifier = Modifier.align(Alignment.TopStart))
        }
    if (showTranslate) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        TranslationSheet(
            status = TranslationStatus(
                running = s.translationPhase?.running == true,
                phase = s.translationPhase,
                chapterTitle = s.title,
                text = s.translating,
                done = s.translationDone,
                total = s.translationTotal,
                hasTranslation = s.translated != null,
                showing = s.showTranslation,
                error = s.translationError,
                fromCache = s.translationFromCache,
                canStart = s.blocks.isNotEmpty(),
                attempted = s.translationAttempted,
                legacy = s.legacyTranslation,
            ),
            onStart = vm::startTranslation,
            onStop = vm::stopTranslation,
            onShow = vm::setShowTranslation,
            onDismiss = { showTranslate = false },
            novelKey = vm.novelKey,
        )
        }
    }

        dev.sakura.app.ui.SakuraSnackbarHost(readerSnackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (uiVisible && !showTranslate) 76.dp else 12.dp))
    }
    }

    if (viewer != null) ImageViewer(viewer, onClose = { viewer = null })

    if (showChapters) {
        val current = s.chapters.indexOfFirst { it.path == s.chapterPath }
        // Шторка занимает не весь экран: верх остаётся свободным, и свайп вниз закрывает её, а не открывает шторку уведомлений.
        ModalBottomSheet(
            onDismissRequest = { showChapters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { SheetHandle() },
        ) {
            ApplyDialogSystemBars(
                navigationBackground = BottomSheetDefaults.ContainerColor,
                statusBackground = bg,
            )
            val sheetState = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
            LazyColumn(state = sheetState, modifier = Modifier.fillMaxHeight(0.7f)) {
                itemsIndexed(s.chapters, key = { _, c -> c.path }) { i, c ->
                    val isCurrent = i == current
                    ListItem(
                        headlineContent = { Text(c.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        colors = if (isCurrent) {
                            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        } else {
                            ListItemDefaults.colors()
                        },
                        modifier = Modifier.clickable {
                            showChapters = false
                            if (!isCurrent) onOpenChapter(c.path)
                        },
                    )
                }
            }
        }
    }

    if (showSpeech) {
        val start = if (webView == null) listState.firstVisibleItemIndex else 0
        val speechBlocks = remember(displayedBlocks, start) {
            displayedBlocks.asSequence().drop(start).mapNotNull { block ->
                when (block) { is Block.Paragraph -> block.text.text; is Block.Heading -> block.text; else -> null }
            }.toList()
        }
        ReaderSpeechDialog(speech, speechBlocks, onDismiss = { showSpeech = false })
    }


    if (showFind) {
        var query by remember { mutableStateOf("") }
        val matches = remember(query, displayedBlocks) {
            if (query.isBlank() || webView != null) emptyList() else displayedBlocks.mapIndexedNotNull { index, block ->
                val text = when (block) { is Block.Paragraph -> block.text.text; is Block.Heading -> block.text; else -> "" }
                val match = text.indexOf(query, ignoreCase = true)
                if (match < 0) null else index to text.substring((match - 40).coerceAtLeast(0), (match + query.length + 100).coerceAtMost(text.length))
            }
        }
        LaunchedEffect(query, webView) {
            if (query.isBlank()) webView?.clearMatches() else webView?.findAllAsync(query)
        }
        SakuraAlertDialog(onDismissRequest = { showFind = false; webView?.clearMatches() },
            title = { Text(uiText(R.string.reader_find)) },
            text = { Column {
                androidx.compose.material3.OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (webView != null) Row {
                    TextButton(onClick = { webView.findNext(false) }) { Text(uiText(R.string.reader_find_prev)) }
                    TextButton(onClick = { webView.findNext(true) }) { Text(uiText(R.string.reader_find_next)) }
                } else LazyColumn(Modifier.fillMaxHeight(0.45f)) {
                    itemsIndexed(matches) { _, match ->
                        Text(match.second, modifier = Modifier.fillMaxWidth().clickable {
                            showFind = false
                            scope.launch { listState.scrollToItem(match.first) }
                        }.padding(10.dp))
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { showFind = false; webView?.clearMatches() }) { Text(uiText(R.string.ui_162)) } })
    }

    if (showAutoDialog) {
        var speed by remember { mutableStateOf(vm.prefs.autoScrollSpeed.value) }
        SakuraAlertDialog(
            onDismissRequest = { showAutoDialog = false },
            title = { Text(uiText(R.string.ui_181)) },
            text = {
                Column {
                    Text(uiText(R.string.ui_182, speed.toInt()), style = MaterialTheme.typography.bodyMedium)
                    Slider(value = speed, onValueChange = { speed = it }, valueRange = 10f..300f)
                    Text(uiText(R.string.ui_183), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.prefs.setAutoScrollSpeed(speed)
                    showAutoDialog = false
                    uiVisible = false
                    autoScroll = true
                }) { Text(uiText(R.string.ui_184)) }
            },
            dismissButton = { TextButton(onClick = { showAutoDialog = false }) { Text(uiText(R.string.ui_103)) } },
        )
    }

    if (showSettings) {
        val ctx = LocalContext.current
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { SheetHandle() },
        ) {
            ApplyDialogSystemBars(
                navigationBackground = BottomSheetDefaults.ContainerColor,
                statusBackground = bg,
            )
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
                MenuRow(
                    icon = if (s.bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    text = if (s.bookmarked) uiText(R.string.ui_185) else uiText(R.string.ui_186),
                ) { showSettings = false; vm.toggleBookmark() }
                if (!vm.isLocal) MenuRow(
                    icon = Icons.Default.Download,
                    text = when {
                        s.downloading -> uiText(R.string.ui_187)
                        s.downloaded -> uiText(R.string.ui_188)
                        else -> uiText(R.string.ui_189)
                    },
                    enabled = !s.downloading,
                ) { showSettings = false; vm.toggleDownload() }
                MenuRow(
                    icon = Icons.Default.Translate,
                    text = when {
                        s.translating != null -> uiText(R.string.ui_159)
                        s.translated != null && s.showTranslation -> uiText(R.string.ui_190)
                        else -> uiText(R.string.ui_191)
                    },
                    enabled = s.blocks.isNotEmpty(),
                ) { showSettings = false; autoScroll = false; showTranslate = true }
                MenuRow(Icons.Default.Timer, uiText(R.string.ui_181), enabled = !pagedReader) { showSettings = false; showAutoDialog = true }
                MenuRow(Icons.Default.Search, uiText(R.string.reader_find)) { showSettings = false; autoScroll = false; showFind = true }
                MenuRow(Icons.Default.PlayArrow, uiText(R.string.reader_speech)) { showSettings = false; autoScroll = false; showSpeech = true }
                MenuRow(Icons.Default.Settings, uiText(R.string.ui_192)) { showSettings = false; onSettings() }
            }
        }
    }
}

/** Своя «ручка» шторки: стандартная даёт слишком большой отступ сверху. */
@Composable
private fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(32.dp)
                .height(4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), androidx.compose.foundation.shape.CircleShape)
        )
    }
}

@Composable
private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.alpha(if (enabled) 1f else 0.4f))
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.alpha(if (enabled) 1f else 0.4f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BlockView(
    b: Block,
    fontSize: Float,
    family: FontFamily,
    ts: ReaderTextStyle,
    imageSite: String,
    imageHeaders: Map<String, String>,
    localImages: Map<String, String>,
    onTap: () -> Unit,
    onImage: (Any?) -> Unit,
) {
    when (b) {
        is Block.Paragraph -> androidx.compose.material3.Text(
            text = b.text,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * ts.lineMul).sp,
            fontFamily = family,
            fontWeight = if (ts.bold) FontWeight.Bold else if (ts.weight != 400) FontWeight(ts.weight.coerceIn(100, 900)) else null,
            letterSpacing = ts.letterSpacing.sp,
            fontStyle = if (ts.italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
            textAlign = when (ts.align) {
                "left" -> androidx.compose.ui.text.style.TextAlign.Start
                "center" -> androidx.compose.ui.text.style.TextAlign.Center
                "justify" -> androidx.compose.ui.text.style.TextAlign.Justify
                "right" -> androidx.compose.ui.text.style.TextAlign.End
                else -> androidx.compose.ui.text.style.TextAlign.Unspecified
            },
            style = androidx.compose.ui.text.TextStyle(
                textIndent = if (ts.indent) androidx.compose.ui.text.style.TextIndent(firstLine = (fontSize * 1.6f).sp) else null,
                shadow = if (ts.shadow) androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.5f), androidx.compose.ui.geometry.Offset(2f, 2f), 3f) else null,
            ),
            modifier = Modifier.padding(vertical = (ts.gap / 2f).dp),
        )
        is Block.Heading -> androidx.compose.material3.Text(
            text = b.text,
            fontSize = (fontSize * (1.5f - 0.1f * (b.level - 1).coerceAtMost(3))).sp,
            fontWeight = FontWeight.Bold,
            fontFamily = family,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        is Block.Image -> {
            // Скачанная иллюстрация берётся с диска, иначе из сети. Обычное нажатие по ней, как и по тексту, показывает панели;
            // на весь экран картинка открывается долгим нажатием.
            val local = localImages[b.url]
            val model: Any = if (local != null) java.io.File(local) else originalImageModel(b.url, imageSite, imageHeaders)
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .combinedClickable(onClick = onTap, onLongClick = { onImage(model) }),
            )
        }
        // Цвет линии берём от цвета текста читалки (с прозрачностью): на тёмном фоне получается серая, на светлом тёмно-серая.
        Block.Divider -> HorizontalDivider(Modifier.padding(vertical = 12.dp), color = LocalContentColor.current.copy(alpha = 0.35f))
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Настройки вида абзаца в читалке: интервалы, выравнивание и начертание. */
internal data class ReaderTextStyle(
    val lineMul: Float,
    val gap: Float,
    val align: String,
    val indent: Boolean,
    val bold: Boolean,
    val italic: Boolean,
    val shadow: Boolean,
    val letterSpacing: Float = 0f,
    val weight: Int = 400,
)
