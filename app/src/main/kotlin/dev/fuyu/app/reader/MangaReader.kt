package dev.fuyu.app.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import coil3.compose.AsyncImage
import dev.fuyu.app.source.MangaServices
import dev.fuyu.app.source.SourceBrowserRequired
import dev.fuyu.app.ui.SourceBrowserButton
import dev.fuyu.app.ui.chapterLabel
import dev.sakura.app.R
import dev.sakura.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File

private const val RTL = "rtl"
private const val LTR = "ltr"
private const val VERTICAL = "vertical"
private const val WEBTOON = "webtoon"
private val modes = listOf(RTL, LTR, VERTICAL, WEBTOON)
private fun modeLabel(mode: String): Int = when (mode) {
    RTL -> R.string.manga_rtl
    LTR -> R.string.manga_ltr
    VERTICAL -> R.string.manga_vertical
    else -> R.string.manga_webtoon
}

@Composable
fun ReaderModeDialog(onSelect: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_reader", Context.MODE_PRIVATE) }
    val selected = prefs.getString("mode", RTL) ?: RTL
    AlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.manga_mode)) },
        text = {
            Column {
                modes.forEach { mode ->
                    Row(Modifier.fillMaxWidth().clickable {
                        prefs.edit().putString("mode", mode).apply()
                        onSelect?.invoke(mode)
                        onDismiss()
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected == mode, null)
                        Text(uiText(modeLabel(mode)), Modifier.padding(start = 12.dp))
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.manga_cancel)) } })
}

private fun Context.activity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun MangaReader(services: MangaServices, source: String, path: String, chapterId: Long,
    onBack: () -> Unit, onChapter: (Long) -> Unit) {
    val context = LocalContext.current
    val window = remember(context) { context.activity()?.window }
    DisposableEffect(window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val prefs = remember(context) { context.getSharedPreferences("fuyu_reader", Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(prefs.getString("mode", RTL) ?: RTL) }
    var modeDialog by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var manga by remember(source, path) { mutableStateOf(services.get(source, path)) }
    val loader = remember(source, path, chapterId) { ChaptersLoader(services.parsers) }
    var pages by remember(source, path, chapterId) { mutableStateOf<List<ReaderPage>>(emptyList()) }
    var error by remember(source, path, chapterId) { mutableStateOf(false) }
    var browser by remember(source, path, chapterId) { mutableStateOf<SourceBrowserRequired?>(null) }
    var loaded by remember(source, path, chapterId) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val savedPage = remember(source, path, chapterId) {
        services.positions.get(source, path, chapterId.toString())?.index ?: 0
    }
    LaunchedEffect(source, path, chapterId, retry) {
        error = false
        browser = null
        loaded = false
        pages = emptyList()
        try {
            var current = requireNotNull(manga) { "Missing manga" }
            if (current.chapters.orEmpty().none { it.id == chapterId }) {
                current = services.details(current)
                manga = current
            }
            loader.init(current)
            loader.loadSingleChapter(chapterId)
            loaded = true
            pages = loader.snapshot()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceBrowserRequired) {
            browser = e
            error = true
        } catch (_: Exception) {
            error = true
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (error) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(uiText(R.string.manga_error), color = Color.White)
                browser?.let { SourceBrowserButton(it) { retry++ } }
                TextButton(onClick = { retry++ }) { Text(uiText(R.string.manga_retry)) }
                TextButton(onClick = onBack) { Text(uiText(R.string.manga_close)) }
            }
        } else if (pages.isEmpty()) {
            if (loaded) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(uiText(R.string.manga_no_pages), color = Color.White)
                    TextButton(onClick = onBack) { Text(uiText(R.string.manga_close)) }
                }
            } else CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else {
            val initial = pages.indexOfPosition(chapterId, savedPage)?.coerceIn(pages.indices) ?: 0
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = initial)
            val pagerState = rememberPagerState(initialPage = initial) { pages.size }
            val index = if (mode == WEBTOON) listState.firstVisibleItemIndex else pagerState.currentPage
            val page = pages.getOrNull(index.coerceAtMost(pages.lastIndex))
            val current = manga
            val allChapters = current?.chapters.orEmpty()
            val activeChapter = allChapters.find { it.id == page?.chapterId }
            val chapters = allChapters.inBranch(page?.chapterId)
            val chapterIndex = chapters.indexOfFirst { it.id == page?.chapterId }
            val pageCount = pages.count { it.chapterId == page?.chapterId }
            var lastChapter by remember(source, path, chapterId) { mutableStateOf<Long?>(null) }
            LaunchedEffect(page?.chapterId) {
                if (current != null && activeChapter != null && lastChapter != activeChapter.id) {
                    services.opened(current, activeChapter)
                    lastChapter = activeChapter.id
                }
            }
            LaunchedEffect(page?.chapterId, page?.index, pageCount) {
                if (current != null && page != null && activeChapter != null) {
                    services.positions.save(source, path, page.chapterId.toString(), page.index, 0, false)
                    if (page.index >= pageCount - 1) services.read(current, activeChapter)
                }
            }
            var previousMode by remember { mutableStateOf(mode) }
            LaunchedEffect(mode) {
                if (previousMode != mode) {
                    if (mode == WEBTOON) listState.scrollToItem(pagerState.currentPage.coerceIn(pages.indices))
                    else pagerState.scrollToPage(listState.firstVisibleItemIndex.coerceIn(pages.indices))
                    previousMode = mode
                }
            }
            var attemptedNext by remember(source, path, chapterId) { mutableStateOf<Set<Long>>(emptySet()) }
            val last = pages.lastOrNull()?.chapterId
            val nearEnd = index >= pages.size - 3
            LaunchedEffect(mode, nearEnd, last) {
                if (mode == WEBTOON && current != null && last != null && nearEnd && last !in attemptedNext) {
                    try {
                        val added = loader.loadPrevNextChapter(current.copy(chapters = chapters), last, true, page?.chapterId)
                        attemptedNext = attemptedNext + last
                        if (added) pages = loader.snapshot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        attemptedNext = attemptedNext + last
                    }
                }
            }
            if (mode == WEBTOON) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(pages, key = { it.chapterId.toString() + ":" + it.id }) { item ->
                        WebtoonPage(services, item) { controls = !controls }
                    }
                }
            } else if (mode == VERTICAL) {
                VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { i ->
                    pages.getOrNull(i)?.let { PagedImage(services, it) { controls = !controls } }
                }
            } else {
                HorizontalPager(state = pagerState, reverseLayout = mode == RTL, modifier = Modifier.fillMaxSize()) { i ->
                    pages.getOrNull(i)?.let { PagedImage(services, it) { controls = !controls } }
                }
            }
            if (controls) {
                Surface(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) }
                        Column(Modifier.weight(1f)) {
                            Text(current?.title.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text(activeChapter?.let { chapterLabel(it) }.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                        IconButton(onClick = { modeDialog = true }) { Icon(Icons.Default.Settings, uiText(R.string.manga_mode)) }
                    }
                }
                Surface(Modifier.fillMaxWidth().align(Alignment.BottomCenter), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(enabled = chapterIndex > 0, onClick = { chapters[chapterIndex - 1].let { onChapter(it.id) } }) {
                            Icon(Icons.Default.KeyboardArrowLeft, uiText(R.string.manga_previous))
                        }
                        Text(uiText(R.string.manga_page, (page?.index ?: 0) + 1, pageCount),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        IconButton(enabled = chapterIndex >= 0 && chapterIndex < chapters.lastIndex,
                            onClick = { chapters[chapterIndex + 1].let { onChapter(it.id) } }) {
                            Icon(Icons.Default.KeyboardArrowRight, uiText(R.string.manga_next))
                        }
                    }
                }
            }
        }
        if (modeDialog) ReaderModeDialog(onSelect = { mode = it }, onDismiss = { modeDialog = false })
    }
}

@Composable
private fun imageFile(services: MangaServices, page: ReaderPage, retry: Int): Pair<File?, Exception?> {
    var failed by remember(page, retry) { mutableStateOf<Exception?>(null) }
    val file by produceState<File?>(null, page, retry) {
        value = null
        try { value = services.pageFile(page.toMangaPage()) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = e }
    }
    return file to failed
}

@Composable
private fun PagedImage(services: MangaServices, page: ReaderPage, tap: () -> Unit) {
    var retry by remember(page) { mutableIntStateOf(0) }
    val (file, failed) = imageFile(services, page, retry)
    var scale by remember(page) { mutableFloatStateOf(1f) }
    var offset by remember(page) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 4f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            file != null -> AsyncImage(file, null, Modifier.fillMaxSize()
                .pointerInput(page) {
                    detectTapGestures(onTap = { tap() }, onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2f
                        offset = Offset.Zero
                    })
                }
                .transformable(transform, canPan = { scale > 1f })
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }, contentScale = ContentScale.Fit)
            failed is SourceBrowserRequired -> SourceBrowserButton(failed) { retry++ }
            failed != null -> TextButton(onClick = { retry++ }) { Text(uiText(R.string.manga_retry)) }
            else -> CircularProgressIndicator()
        }
    }
}

@Composable
private fun WebtoonPage(services: MangaServices, page: ReaderPage, tap: () -> Unit) {
    var retry by remember(page) { mutableIntStateOf(0) }
    val (file, failed) = imageFile(services, page, retry)
    val ratio by produceState(0.7f, file) {
        if (file != null) value = withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            if (options.outWidth > 0 && options.outHeight > 0) options.outWidth.toFloat() / options.outHeight else 0.7f
        }
    }
    if (file != null) {
        AsyncImage(file, null, Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.05f, 10f))
            .pointerInput(page) { detectTapGestures(onTap = { tap() }) }, contentScale = ContentScale.FillWidth)
    } else Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        if (failed is SourceBrowserRequired) SourceBrowserButton(failed) { retry++ }
        else if (failed != null) TextButton(onClick = { retry++ }) { Text(uiText(R.string.manga_retry)) }
        else CircularProgressIndicator()
    }
}

/** Keep navigation within the selected translation or edition. */
internal fun List<MangaChapter>.inBranch(chapterId: Long?): List<MangaChapter> {
    val current = firstOrNull { it.id == chapterId } ?: return emptyList()
    return filter { it.branch == current.branch }
}
