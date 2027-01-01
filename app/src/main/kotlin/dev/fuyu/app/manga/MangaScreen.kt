// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

@Composable
internal fun MangaScreen(onBack: () -> Unit, onOpenWeb: (String) -> Unit, vm: MangaViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val detailStates = remember { mutableMapOf<String, LazyListState>() }
    val detailsListState = detailStates.getOrPut(state.manga?.let { mangaKey(it.source.name, it.id) }.orEmpty()) { LazyListState() }
    val catalogGridState = rememberSaveable(state.source?.name, saver = LazyGridState.Saver) { LazyGridState() }
    var readerSettings by rememberSaveable { mutableStateOf(false) }
    fun back() { if (!vm.back()) onBack() }
    LaunchedEffect(state.stage) {
        if (state.stage != MangaStage.READER) readerSettings = false
    }
    BackHandler(enabled = readerSettings || state.stage != MangaStage.SOURCES) {
        if (readerSettings) readerSettings = false else back()
    }
    when (state.stage) {
        MangaStage.SOURCES -> Unit
        MangaStage.CATALOG -> dev.fuyu.app.ui.FuyuCatalog(state, vm, ::back, onOpenWeb, catalogGridState)
        MangaStage.DETAILS -> dev.fuyu.app.ui.FuyuMangaDetails(state, vm, ::back, onOpenWeb, detailsListState)
        MangaStage.EDIT -> state.manga?.let { dev.fuyu.app.ui.FuyuEditManga(it, vm, ::back) }
        MangaStage.MIGRATE -> state.manga?.let { dev.fuyu.app.ui.FuyuMigrationScreen(it, vm, ::back, state.alternatives) }
        MangaStage.READER -> {
            if (state.session != null) {
                val session = requireNotNull(state.session)
                val book = remember(session) {
                    if (session.manga.source == LocalMangaSource) vm.localBook(session.manga.id) else null
                }
                Box(Modifier.fillMaxSize()) {
                    if (book?.kind == LocalKind.EPUB) {
                        EpubReaderScreen(state, vm, book, ::back, onOpenWeb)
                    } else {
                        MangaReaderScreen(state, vm, ::back, onOpenWeb, readerSettings) { readerSettings = true }
                        if (readerSettings) MangaReaderSettingsScreen(state, vm) { readerSettings = false }
                    }
                }
            }
            else ReaderLoadingScreen(state.error, ::back, vm::retry, onOpenWeb, { vm.enableSource(it) })
        }
    }
}

/** Sakura keeps system bars visible until the reader session is ready. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderLoadingScreen(error: Throwable?, onBack: () -> Unit, retry: () -> Unit,
    onOpenWeb: (String) -> Unit, onEnableSource: (String) -> Unit) {
    val view = LocalView.current
    LaunchedEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
            ?: generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()?.window
        if (window != null) WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }
    Scaffold(topBar = {
        TopAppBar(title = {}, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        })
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
            if (error != null) MangaError(error, retry, onOpenWeb, onEnableSource) else CircularProgressIndicator()
        }
    }
}

/** Sakura's cover surface and loading state, using the Fuyu source-aware loader. */
@Composable
internal fun CoverImage(model: Any?, loader: ImageLoader, modifier: Modifier, description: String? = null) {
    var loading by remember(model) { mutableStateOf(model != null) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        AsyncImage(model = model, imageLoader = loader, contentDescription = description,
            contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
            onLoading = { loading = true }, onSuccess = { loading = false }, onError = { loading = false })
        if (loading && model != null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
internal fun MangaCover(manga: Manga, loader: ImageLoader, modifier: Modifier, large: Boolean = false, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    val url = if (large) manga.largeCoverUrl ?: manga.coverUrl else manga.coverUrl
    val request = remember(context, url, manga.source.name, large) { mangaCoverRequest(context, manga, large) }
    if (scale == ContentScale.Crop) CoverImage(if (url.isNullOrBlank()) null else request, loader, modifier, manga.title)
    else AsyncImage(model = request, imageLoader = loader, contentDescription = manga.title, contentScale = scale, modifier = modifier)
}

internal fun mangaCoverRequest(context: android.content.Context, manga: Manga, large: Boolean): ImageRequest {
    val url = if (large) manga.largeCoverUrl ?: manga.coverUrl else manga.coverUrl
    return ImageRequest.Builder(context).data(url)
        .httpHeaders(NetworkHeaders.Builder().set(MANGA_SOURCE_HEADER, manga.source.name).build())
        .build()
}

internal fun chapterLabel(chapter: MangaChapter): String =
    chapter.title?.takeIf { it.isNotBlank() }
        ?: chapter.numberString()?.let { uiText(R.string.manga_chapter, it) }
        ?: uiText(R.string.manga_unnamed_chapter)

@Composable
internal fun MangaError(error: Throwable, retry: () -> Unit, onOpenWeb: (String) -> Unit,
    onEnableSource: ((String) -> Unit)? = null) {
    val disabled = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
        .take(8).filterIsInstance<SourceDisabled>().firstOrNull()
    val browser = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
        .take(8).filterIsInstance<MangaBrowserActionRequired>().firstOrNull()
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (disabled != null) uiText(R.string.kt_source_disabled)
            else if (browser != null) uiText(R.string.manga_browser_required)
            else (error.localizedMessage ?: uiText(R.string.manga_error)).take(250),
            color = MaterialTheme.colorScheme.error,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (disabled != null && onEnableSource != null) {
                TextButton(onClick = { onEnableSource(disabled.sourceName); retry() }) { Text(uiText(R.string.kt_enable_source)) }
            } else TextButton(onClick = retry) { Text(uiText(R.string.manga_retry)) }
            browser?.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { url ->
                TextButton(onClick = { onOpenWeb(url) }) { Text(uiText(R.string.manga_open_site)) }
            }
        }
    }
}

internal fun catalogSortLabel(order: org.koitharu.kotatsu.parsers.model.SortOrder): String {
    val name = order.name
    return when (name) {
        "UPDATED" -> uiText(R.string.catalog_updated)
        "UPDATED_ASC" -> uiText(R.string.catalog_updated_asc)
        "POPULARITY" -> uiText(R.string.catalog_popular)
        "POPULARITY_ASC" -> uiText(R.string.catalog_popular_asc)
        "RATING" -> uiText(R.string.catalog_rating)
        "RATING_ASC" -> uiText(R.string.catalog_rating_asc)
        "NEWEST" -> uiText(R.string.catalog_newest)
        "NEWEST_ASC" -> uiText(R.string.catalog_oldest)
        "ALPHABETICAL" -> uiText(R.string.sort_title)
        "ALPHABETICAL_DESC" -> uiText(R.string.catalog_title_desc)
        "ADDED" -> uiText(R.string.sort_added)
        "ADDED_ASC" -> uiText(R.string.catalog_added_asc)
        "RELEVANCE" -> uiText(R.string.catalog_relevance)
        "POPULARITY_HOUR" -> uiText(R.string.catalog_popular_hour)
        "POPULARITY_TODAY" -> uiText(R.string.catalog_popular_today)
        "POPULARITY_WEEK" -> uiText(R.string.catalog_popular_week)
        "POPULARITY_MONTH" -> uiText(R.string.catalog_popular_month)
        "POPULARITY_YEAR" -> uiText(R.string.catalog_popular_year)
        else -> name
    }
}
