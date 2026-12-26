// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import org.jsoup.Jsoup
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koin.androidx.compose.koinViewModel

/** Source catalog, manga details and chapter selection. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaScreen(
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
    vm: MangaViewModel = koinViewModel(),
    root: Boolean = false,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    fun back() { if (!vm.back()) onBack() }
    BackHandler(enabled = !root || s.stage != MangaStage.SOURCES) { back() }
    if (s.stage == MangaStage.READER && s.session != null) {
        MangaReaderScreen(s, vm, onBack = ::back, onOpenWeb = onOpenWeb)
        return
    }
    Scaffold(topBar = {
        TopAppBar(
            title = {
                Text(when (s.stage) {
                    MangaStage.SOURCES -> uiText(R.string.manga_sources)
                    MangaStage.CATALOG -> s.source?.title.orEmpty()
                    MangaStage.DETAILS, MangaStage.READER -> s.manga?.title.orEmpty()
                }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            navigationIcon = {
                if (!root || s.stage != MangaStage.SOURCES) IconButton(onClick = ::back) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.manga_back))
                }
            },
            actions = {
                if (s.stage == MangaStage.CATALOG && s.catalogOrders.size > 1) {
                    var sortOpen by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.Box {
                        IconButton(onClick = { sortOpen = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, uiText(R.string.library_sort))
                        }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            s.catalogOrders.forEach { order ->
                                DropdownMenuItem(text = { Text(catalogSortLabel(order)) },
                                    onClick = { sortOpen = false; vm.setCatalogOrder(order) })
                            }
                        }
                    }
                }
                if (s.stage == MangaStage.DETAILS) s.manga?.let { manga ->
                    val entries by vm.entries.collectAsStateWithLifecycle()
                    val favorite = entries.any { it.source == manga.source.name && it.id == manga.id && it.favorite }
                    var assigning by rememberSaveable { mutableStateOf(false) }
                    if (favorite) IconButton(onClick = { assigning = true }) {
                        Icon(Icons.AutoMirrored.Filled.Label, uiText(R.string.category_assign))
                    }
                    if (assigning && favorite) dev.fuyu.app.ui.CategoryAssignDialog(
                        key = mangaKey(manga.source.name, manga.id), vm = vm, onDismiss = { assigning = false },
                    )
                    IconButton(onClick = { vm.toggleFavorite(manga) }) {
                        Icon(if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            uiText(if (favorite) R.string.favorite_remove else R.string.favorite_add))
                    }
                }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.error?.let { MangaError(it, vm::retry, onOpenWeb) }
            when (s.stage) {
                MangaStage.SOURCES -> {
                    var query by rememberSaveable { mutableStateOf("") }
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        label = { Text(uiText(R.string.manga_filter_sources)) },
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                    val sources = remember(query, vm) {
                        val q = query.trim()
                        vm.sources.filter { q.isEmpty() || it.title.contains(q, true) ||
                            it.locale.contains(q, true) || it.name.contains(q, true) }
                    }
                    Text(uiText(R.string.manga_source_count, sources.size), modifier = Modifier.padding(horizontal = 16.dp))
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(sources, key = { it.name }) { source ->
                            ListItem(
                                headlineContent = { Text(source.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(source.locale.ifBlank { uiText(R.string.manga_all_languages) }) },
                                modifier = Modifier.clickable { vm.openSource(source) },
                            )
                        }
                    }
                }
                MangaStage.CATALOG -> {
                    var query by rememberSaveable(s.source?.name) { mutableStateOf(s.query) }
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        label = { Text(uiText(R.string.manga_search)) },
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
                        trailingIcon = { IconButton(onClick = { vm.search(query) }) {
                            Icon(Icons.Default.Search, uiText(R.string.manga_search))
                        } },
                    )
                    if (!s.loading && s.error == null && s.catalog.isEmpty()) {
                        Text(uiText(R.string.manga_empty), modifier = Modifier.padding(16.dp))
                    }
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(s.catalog, key = { "${it.source.name}:${it.id}" }) { manga ->
                            ListItem(
                                headlineContent = { Text(manga.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { if (manga.authors.isNotEmpty()) Text(manga.authors.joinToString()) },
                                leadingContent = { MangaCover(manga, vm.coverLoader, Modifier.size(60.dp, 85.dp)) },
                                modifier = Modifier.clickable { vm.openManga(manga) },
                            )
                        }
                        if (s.hasMore) item {
                            TextButton(vm::loadMore, enabled = !s.loading, modifier = Modifier.fillMaxWidth()) {
                                Text(uiText(R.string.manga_more))
                            }
                        }
                    }
                }
                MangaStage.DETAILS -> s.manga?.let { manga ->
                    val chapters = manga.chapters.orEmpty().distinctBy { it.id }
                    val last = vm.position(manga)
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                MangaCover(manga, vm.coverLoader, Modifier.size(110.dp, 155.dp), large = true)
                                Column(Modifier.weight(1f)) {
                                    Text(manga.title, style = MaterialTheme.typography.titleLarge)
                                    if (manga.authors.isNotEmpty()) Text(manga.authors.joinToString())
                                    val description = remember(manga.description) { Jsoup.parse(manga.description.orEmpty()).text() }
                                    if (description.isNotBlank()) Text(description, maxLines = 5, overflow = TextOverflow.Ellipsis)
                                    Button(onClick = { vm.resume(manga) }, enabled = chapters.isNotEmpty() && !s.loading) {
                                        Text(uiText(if (last == null) R.string.manga_read else R.string.manga_resume))
                                    }
                                }
                            }
                        }
                        if (!s.loading && chapters.isEmpty()) item {
                            Text(uiText(R.string.manga_no_chapters), modifier = Modifier.padding(16.dp))
                        }
                        items(chapters.asReversed(), key = { it.id }) { chapter ->
                            ListItem(
                                headlineContent = { Text(chapterLabel(chapter)) },
                                supportingContent = {
                                    val subtitle = listOfNotNull(chapter.branch, chapter.scanlator).distinct().joinToString(" · ")
                                    if (subtitle.isNotBlank()) Text(subtitle)
                                },
                                trailingContent = {
                                    if (last != null && chapter.id == last.chapterId) Text(uiText(R.string.manga_saved_page, last.pageIndex + 1))
                                },
                                modifier = Modifier.clickable { vm.openChapter(chapter) },
                            )
                        }
                    }
                }
                MangaStage.READER -> if (s.loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                } else Unit
            }
        }
    }
}

@Composable
internal fun MangaCover(manga: Manga, loader: ImageLoader, modifier: Modifier, large: Boolean = false) {
    val context = LocalContext.current
    val url = if (large) manga.largeCoverUrl ?: manga.coverUrl else manga.coverUrl
    val request = remember(context, url, manga.source.name) {
        ImageRequest.Builder(context).data(url)
            .httpHeaders(NetworkHeaders.Builder().set(MANGA_SOURCE_HEADER, manga.source.name).build())
            .build()
    }
    AsyncImage(model = request, imageLoader = loader, contentDescription = manga.title,
        contentScale = ContentScale.Crop, modifier = modifier)
}

internal fun chapterLabel(chapter: MangaChapter): String =
    chapter.title?.takeIf { it.isNotBlank() }
        ?: chapter.numberString()?.let { uiText(R.string.manga_chapter, it) }
        ?: uiText(R.string.manga_unnamed_chapter)

@Composable
internal fun MangaError(error: Throwable, retry: () -> Unit, onOpenWeb: (String) -> Unit) {
    val browser = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
        .take(8).filterIsInstance<MangaBrowserActionRequired>().firstOrNull()
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (browser != null) uiText(R.string.manga_browser_required)
            else (error.localizedMessage ?: uiText(R.string.manga_error)).take(250),
            color = MaterialTheme.colorScheme.error,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = retry) { Text(uiText(R.string.manga_retry)) }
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
