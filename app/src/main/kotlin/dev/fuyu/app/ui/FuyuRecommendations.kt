// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.fuyu.app.R
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.model.Manga

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecommendationContent(vm: MangaViewModel, cache: DiscoveryCache, reload: Int,
    expanded: String?, onExpand: (String) -> Unit, onLoading: (Boolean) -> Unit, onSearch: (String) -> Unit) {
    val context = LocalContext.current
    val options by vm.recommendationOptions.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val pinned = remember(context) { context.getSharedPreferences("fuyu_sources", 0).getStringSet("pinned", emptySet()).orEmpty().toSet() }
    LaunchedEffect(reload) {
        if (reload == 0) return@LaunchedEffect
        onLoading(true)
        cache.recommendationFailures = 0
        try {
            val sources = vm.sources.filter { source ->
                (if (options.sources.isNotEmpty()) source.name in options.sources
                    else if (pinned.isNotEmpty()) source.name in pinned else sourceRank(source.locale) == 1) &&
                    (options.languages.isEmpty() || source.locale in options.languages)
            }.take(8)
            val gate = Semaphore(3)
            val (local, tags, external) = coroutineScope {
                val local = sources.map { source -> async {
                    gate.withPermit {
                        try { vm.searchSource(source, "") }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { cache.recommendationFailures++; emptyList() }
                    }
                } }
                val tags = if (options.personal) entries.filter { it.favorite || it.lastRead > 0 }
                    .sortedByDescending { it.lastRead }.take(6).map { entry -> async {
                        gate.withPermit {
                            try { vm.recommendationSeedTags(entry) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { emptySet() }
                        }
                    } } else emptyList()
                val seeds = if (options.shareTitles) entries.filter { it.favorite }.sortedByDescending { it.lastRead }
                    .take(3).map { it.title } else emptyList()
                val external = options.catalogs.map { catalog -> async {
                    gate.withPermit {
                        try { vm.externalRecommendations(catalog, options, seeds) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { cache.recommendationFailures++; emptyList() }
                    }
                } }
                Triple(local.flatMap { it.await() }, tags.flatMap { it.await() }.toSet(), external.flatMap { it.await() })
            }
            cache.recommendations = local
            cache.recommendationTags = tags
            cache.externalRecommendations = external.distinctBy { it.key }
        } finally { onLoading(false) }
    }
    val local = rankRecommendations(cache.recommendations, cache.recommendationTags, options, entries)
    val existing = entries.filter { (options.excludeLibrary && it.favorite) || (options.excludeRead && it.lastRead > 0) }
        .mapTo(hashSetOf()) { it.title.lowercase() }
    val external = cache.externalRecommendations.filter {
        it.catalog in options.catalogs && it.key !in options.hidden && it.title.lowercase() !in existing &&
            it.genres.none { g -> g in options.excludedGenres }
    }.sortedByDescending { if (options.personal) it.genres.count { g -> g in cache.recommendationTags } else 0 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (local.isEmpty() && external.isEmpty()) item {
            Text(uiText(R.string.fuyu_recommend_hint), Modifier.padding(16.dp))
        }
        if (local.isNotEmpty() && (expanded == null || expanded == "sources")) {
            item { FeedHeader(uiText(R.string.fuyu_popular_sources), if (expanded == null) ({ onExpand("sources") }) else null) }
            if (expanded == null) item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(local.take(12), key = { mangaKey(it.source.name, it.id) }) { manga ->
                        RecommendationCard(manga.title, Modifier.width(110.dp), onClick = { vm.openExternal(manga) },
                            onHide = { vm.hideRecommendation(mangaKey(manga.source.name, manga.id)) }) {
                            MangaCover(manga, vm.coverLoader, Modifier.fillMaxSize())
                        }
                    }
                }
            } else items(local.chunked(3), key = { "local:" + mangaKey(it.first().source.name, it.first().id) }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { manga ->
                        RecommendationCard(manga.title, Modifier.weight(1f), { vm.openExternal(manga) },
                            { vm.hideRecommendation(mangaKey(manga.source.name, manga.id)) }) {
                            MangaCover(manga, vm.coverLoader, Modifier.fillMaxSize())
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        external.groupBy { it.catalog }.forEach { (catalog, list) ->
            val id = "catalog:$catalog"
            if (expanded == null || expanded == id) {
                item { FeedHeader(catalog, if (expanded == null) ({ onExpand(id) }) else null) }
                if (expanded == null) item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(list.take(12), key = { it.key }) { manga ->
                            RecommendationCard(manga.title, Modifier.width(110.dp), { onSearch(manga.title) },
                                { vm.hideRecommendation(manga.key) }, catalog) {
                                AsyncImage(manga.cover, manga.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                } else items(list.chunked(3), key = { "external:" + it.first().key }) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { manga ->
                            RecommendationCard(manga.title, Modifier.weight(1f), { onSearch(manga.title) },
                                { vm.hideRecommendation(manga.key) }, catalog) {
                                AsyncImage(manga.cover, manga.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (cache.recommendationFailures > 0) item {
            Text(uiText(R.string.fuyu_partial_failure, cache.recommendationFailures), Modifier.padding(horizontal = 16.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecommendationCard(title: String, modifier: Modifier, onClick: () -> Unit, onHide: () -> Unit,
    catalog: String? = null, cover: @Composable () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(modifier.combinedClickable(onClick = onClick, onLongClick = { menu = true })) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)) {
            cover()
            Surface(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), shape = CircleShape) {
                IconButton(onClick = onHide, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ThumbDown, uiText(R.string.recommend_hide), Modifier.size(18.dp))
                }
            }
        }
        Text(title, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        if (catalog != null) Text(catalog, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecommendationSettings(vm: MangaViewModel, onBack: () -> Unit) {
    val initial by vm.recommendationOptions.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf(initial) }
    var genres by remember { mutableStateOf(draft.excludedGenres.joinToString(", ")) }
    var chooser by remember { mutableStateOf("") }
    BackHandler { if (chooser.isNotEmpty()) chooser = "" else onBack() }
    Scaffold(topBar = {
        TopAppBar(title = { Text(uiText(R.string.fuyu_recommendations)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) }
        }, actions = { TextButton(onClick = {
            vm.saveRecommendations(draft.copy(excludedGenres = genres.split(',').map(::normalizedGenre).filter { it.isNotBlank() }.toSet()))
            onBack()
        }) { Text(uiText(R.string.action_apply)) } })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FuyuCheckRow(uiText(R.string.recommend_personal), draft.personal) { draft = draft.copy(personal = it) } }
            item { FuyuCheckRow(uiText(R.string.recommend_exclude_library), draft.excludeLibrary) { draft = draft.copy(excludeLibrary = it) } }
            item { FuyuCheckRow(uiText(R.string.recommend_exclude_read), draft.excludeRead) { draft = draft.copy(excludeRead = it) } }
            item { FuyuCheckRow(uiText(R.string.recommend_adult), draft.adult) { draft = draft.copy(adult = it) } }
            item { TextButton(onClick = { chooser = "sources" }) { Text(uiText(R.string.home_sources)) } }
            item { TextButton(onClick = { chooser = "languages" }) { Text(uiText(R.string.recommend_languages)) } }
            item { OutlinedTextField(genres, { genres = it }, label = { Text(uiText(R.string.recommend_excluded_genres)) },
                modifier = Modifier.fillMaxWidth(), supportingText = { Text(uiText(R.string.recommend_genre_hint)) }) }
            item { SectionTitle(uiText(R.string.recommend_catalogs)) }
            items(listOf("AniList", "Shikimori", "MangaUpdates")) { catalog ->
                FuyuCheckRow(catalog, catalog in draft.catalogs) {
                    draft = draft.copy(catalogs = if (it) draft.catalogs + catalog else draft.catalogs - catalog)
                }
            }
            item { FuyuCheckRow(uiText(R.string.recommend_share), draft.shareTitles, supporting = uiText(R.string.recommend_share_hint)) {
                draft = draft.copy(shareTitles = it)
            } }
            item { TextButton(onClick = { draft = draft.copy(hidden = emptySet()) }) { Text(uiText(R.string.recommend_reset_hidden)) } }
        }
    }
    if (chooser.isNotEmpty()) {
        val sources = chooser == "sources"
        val choices = if (sources) vm.sources.map { it.name to it.title } else vm.sources.map { it.locale }.distinct()
            .sorted().map { it to sourceLanguage(it) }
        FuyuDialog(onDismissRequest = { chooser = "" },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Scaffold(topBar = { TopAppBar(title = { Text(uiText(if (sources) R.string.home_sources else R.string.recommend_languages)) },
                navigationIcon = { IconButton(onClick = { chooser = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } }) }) { pad ->
                LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp)) {
                    item { TextButton(onClick = {
                        draft = if (sources) draft.copy(sources = emptySet()) else draft.copy(languages = emptySet())
                    }) { Text(uiText(R.string.settings_reset)) } }
                    items(choices, key = { it.first }) { (id, name) ->
                        val set = if (sources) draft.sources else draft.languages
                        FuyuCheckRow(name, id in set) { checked ->
                            val next = if (checked) set + id else set - id
                            draft = if (sources) draft.copy(sources = next) else draft.copy(languages = next)
                        }
                    }
                }
            }
        }
    }
}
