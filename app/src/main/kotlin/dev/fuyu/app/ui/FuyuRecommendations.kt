// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    val enabledSources by vm.sourceSelection.enabled.collectAsStateWithLifecycle()
    val networkChanges = remember(vm) { vm.recommendationNetwork.changes() }
    val wifi by networkChanges.collectAsStateWithLifecycle(initialValue = vm.recommendationNetwork.allowed(true))
    LaunchedEffect(reload, options.copy(hidden = emptySet()), enabledSources, wifi) {
        if (reload == 0 || !vm.recommendationNetwork.allowed(options.wifiOnly)) return@LaunchedEffect
        onLoading(true)
        cache.recommendationFailures = 0
        try {
            vm.recommendationNetwork.guarded(options.wifiOnly) {
                val sources = vm.sources.filter { source ->
                    source.name in enabledSources && (options.sources.isEmpty() || source.name in options.sources) &&
                        (options.adult || source.contentType != org.koitharu.kotatsu.parsers.model.ContentType.HENTAI) &&
                        (options.languages.isEmpty() || source.locale in options.languages)
                }.take(8)
                val gate = Semaphore(3)
                val (local, evidence, external) = coroutineScope {
                    val local = sources.map { source -> async {
                        gate.withPermit {
                            try { vm.searchSource(source, "") }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { cache.recommendationFailures++; emptyList() }
                        }
                    } }
                    val evidence = if (options.personal) entries.filter { it.favorite || it.lastRead > 0 }
                        .sortedByDescending { it.lastRead }.take(12).map { entry -> async {
                            gate.withPermit {
                                val tags = try { vm.recommendationSeedTags(entry) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { emptySet() }
                                ReadingEvidence(tags, entry.lastRead, entry.progress, entry.favorite)
                            }
                        } } else emptyList()
                    val seeds = if (options.shareTitles) entries.filter { it.favorite }.sortedByDescending { it.lastRead }
                        .take(3).map { it.title } else emptyList()
                    val external = async {
                        loadRecommendationCatalogs(options, seeds) { catalog, permitted ->
                            gate.withPermit { vm.externalRecommendations(catalog, options, permitted) }
                        }
                    }
                    val loaded = external.await()
                    cache.recommendationFailures += loaded.failures
                    Triple(local.flatMap { it.await() }, evidence.map { it.await() }, loaded.items)
                }
                cache.recommendations = local
                cache.recommendationEvidence = evidence
                cache.recommendationTags = evidence.flatMap { it.genres }.toSet()
                cache.externalRecommendations = external.distinctBy { it.key }
            }
        } finally { onLoading(false) }
    }
    val localCandidates = cache.recommendations.filter {
        it.source.name in enabledSources && (options.sources.isEmpty() || it.source.name in options.sources) &&
            (options.adult || (it.source as? org.koitharu.kotatsu.parsers.model.ParserMangaSource)?.contentType !=
                org.koitharu.kotatsu.parsers.model.ContentType.HENTAI) &&
            (options.languages.isEmpty() || (it.source as? org.koitharu.kotatsu.parsers.model.ParserMangaSource)?.locale?.let { locale -> locale in options.languages } == true)
    }
    val excluded = entries.filter { (options.excludeLibrary && it.favorite) || (options.excludeRead && it.lastRead > 0) }
    val excludedKeys = excluded.mapTo(hashSetOf()) { it.key } + options.hidden
    val excludedWorks = excluded.map { WorkIdentity(it.key, it.source, it.title, authors = it.authors) }
    val allowedLocal = localCandidates.filter {
        mangaKey(it.source.name, it.id) !in excludedKeys &&
            (options.adult || it.contentRating?.name != "ADULT") &&
            it.tags.none { tag -> normalizedGenre(tag.title) in options.excludedGenres }
    }
    val allowedExternal = cache.externalRecommendations.filter {
        it.catalog in options.catalogs && (it.catalog != "MangaUpdates" || options.shareTitles) && it.key !in options.hidden &&
            excludedWorks.none { saved -> sameWork(saved, WorkIdentity(it.key, it.catalog, it.title, it.aliases, it.authors, it.workIds, it.genres, it.format)) } &&
            (options.excludedGenres.isEmpty() || it.genres.isNotEmpty()) &&
            it.genres.none { g -> normalizedGenre(g) in options.excludedGenres }
    }
    val identities = allowedLocal.map { manga ->
        WorkIdentity(mangaKey(manga.source.name, manga.id), manga.source.name, manga.title, manga.altTitles,
            manga.authors, genres = manga.tags.mapTo(hashSetOf()) { normalizedGenre(it.title) })
    } + allowedExternal.map { manga ->
        WorkIdentity(manga.key, manga.catalog, manga.title, manga.aliases, manga.authors, manga.workIds, manga.genres, manga.format)
    }
    val resolved = rankWorks(identities, cache.recommendationEvidence, options.personal, System.currentTimeMillis())
    val order = resolved.mapIndexed { index, work -> work.primary.key to index }.toMap()
    val ranked = allowedLocal.filter { mangaKey(it.source.name, it.id) in order }
        .sortedBy { order[mangaKey(it.source.name, it.id)] }
    val external = allowedExternal.filter { it.key in order }.sortedBy { order[it.key] }
    var selectedWork by remember { mutableStateOf<ResolvedWork?>(null) }
    fun openVariant(key: String) {
        val local = allowedLocal.find { mangaKey(it.source.name, it.id) == key }
        val other = allowedExternal.find { it.key == key }
        if (local != null) vm.openExternal(local) else if (other != null) onSearch(other.title)
    }
    fun openWork(key: String) {
        val work = resolved.find { it.primary.key == key }
        if (work != null && work.variants.size > 1) selectedWork = work else openVariant(key)
    }
    selectedWork?.let { work ->
        FuyuAlertDialog(onDismissRequest = { selectedWork = null }, title = { Text(uiText(R.string.recommend_catalogs)) },
            text = { Column { work.variants.forEach { variant ->
                TextButton(onClick = { selectedWork = null; openVariant(variant.key) }) { Text(variant.provider + " · " + variant.title) }
            } } }, confirmButton = { TextButton(onClick = { selectedWork = null }) { Text(uiText(R.string.action_close)) } })
    }
    val genres = (ranked.flatMap { it.tags.map { tag -> normalizedGenre(tag.title) } } +
        external.flatMap { it.genres.map(::normalizedGenre) }).filter { it.isNotBlank() }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(12).map { it.key }
    var filter by rememberSaveable { mutableStateOf("all") }
    val selected = filter.takeIf { it == "all" || it == "top" || it in genres } ?: "all"
    val local = when (selected) {
        "all" -> ranked
        "top" -> ranked.sortedByDescending { it.rating }
        else -> ranked.filter { manga -> manga.tags.any { normalizedGenre(it.title) == selected } }
    }
    val filteredExternal = if (selected == "all" || selected == "top") external else
        external.filter { manga -> manga.genres.any { normalizedGenre(it) == selected } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (expanded == null && (ranked.isNotEmpty() || external.isNotEmpty())) item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("all", "top") + genres, key = { it }) { choice ->
                    FilterChip(selected = selected == choice, onClick = { filter = choice }, label = {
                        Text(when (choice) {
                            "all" -> uiText(R.string.port_for_you)
                            "top" -> uiText(R.string.port_popular)
                            else -> genreName(choice)
                        })
                    })
                }
            }
        }
        if (local.isEmpty() && filteredExternal.isEmpty()) item {
            Text(uiText(R.string.fuyu_recommend_hint), Modifier.padding(16.dp))
        }
        if (local.isNotEmpty() && (expanded == null || expanded == "sources")) {
            item { FeedHeader(uiText(R.string.fuyu_popular_sources), if (expanded == null) ({ onExpand("sources") }) else null) }
            if (expanded == null) item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(local.take(12), key = { mangaKey(it.source.name, it.id) }) { manga ->
                        RecommendationCard(manga.title, Modifier.width(110.dp), onClick = { openWork(mangaKey(manga.source.name, manga.id)) },
                            onHide = { vm.hideRecommendation(mangaKey(manga.source.name, manga.id)) }) {
                            MangaCover(manga, vm.coverLoader, Modifier.fillMaxSize())
                        }
                    }
                }
            } else items(local.chunked(3), key = { "local:" + mangaKey(it.first().source.name, it.first().id) }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { manga ->
                        RecommendationCard(manga.title, Modifier.weight(1f), { openWork(mangaKey(manga.source.name, manga.id)) },
                            { vm.hideRecommendation(mangaKey(manga.source.name, manga.id)) }) {
                            MangaCover(manga, vm.coverLoader, Modifier.fillMaxSize())
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        filteredExternal.groupBy { it.catalog }.forEach { (catalog, list) ->
            val id = "catalog:$catalog"
            if (expanded == null || expanded == id) {
                item { FeedHeader(catalog, if (expanded == null) ({ onExpand(id) }) else null) }
                if (expanded == null) item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(list.take(12), key = { it.key }) { manga ->
                            RecommendationCard(manga.title, Modifier.width(110.dp), { openWork(manga.key) },
                                { vm.hideRecommendation(manga.key) }, catalog) {
                                AsyncImage(manga.cover, manga.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                } else items(list.chunked(3), key = { "external:" + it.first().key }) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { manga ->
                            RecommendationCard(manga.title, Modifier.weight(1f), { openWork(manga.key) },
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

@Composable
private fun genreName(genre: String): String = when (normalizedGenre(genre)) {
    "action" -> uiText(R.string.port_genre_action)
    "adventure" -> uiText(R.string.port_genre_adventure)
    "comedy" -> uiText(R.string.port_genre_comedy)
    "drama" -> uiText(R.string.port_genre_drama)
    "fantasy" -> uiText(R.string.port_genre_fantasy)
    "horror" -> uiText(R.string.port_genre_horror)
    "mystery" -> uiText(R.string.port_genre_mystery)
    "romance" -> uiText(R.string.port_genre_romance)
    "sci-fi" -> uiText(R.string.port_genre_scifi)
    "slice of life" -> uiText(R.string.port_genre_slice)
    "supernatural" -> uiText(R.string.port_genre_supernatural)
    "thriller" -> uiText(R.string.port_genre_thriller)
    "psychological" -> uiText(R.string.port_genre_psychological)
    else -> genre
}

@Composable
internal fun RecommendationSettings(vm: MangaViewModel, onBack: () -> Unit) {
    val options by vm.recommendationOptions.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionDenied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) vm.saveRecommendations(vm.recommendationOptions.value.copy(notifications = true))
    }
    var dialog by remember { mutableStateOf("") }
    fun save(value: RecommendationOptions) = vm.saveRecommendations(value)
    dev.fuyu.app.ui.settings.SettingsScaffold(uiText(R.string.fuyu_recommendations), onBack) {
        SettingsToggle(Icons.Default.Person, uiText(R.string.recommend_personal), null, options.personal) { save(options.copy(personal = it)) }
        SettingsToggle(Icons.Default.DoneAll, uiText(R.string.recommend_exclude_read), null, options.excludeRead) { save(options.copy(excludeRead = it)) }
        SettingsToggle(Icons.Default.Favorite, uiText(R.string.recommend_exclude_library), null, options.excludeLibrary) { save(options.copy(excludeLibrary = it)) }
        SettingsToggle(Icons.Default.Warning, uiText(R.string.recommend_adult), null, options.adult) { save(options.copy(adult = it)) }
        SettingsToggle(Icons.Default.Wifi, uiText(R.string.recommend_wifi), null, options.wifiOnly) { save(options.copy(wifiOnly = it)) }
        SettingsToggle(Icons.Default.Notifications, uiText(R.string.recommend_notifications), null, options.notifications) { enabled ->
            permissionDenied = false
            if (!enabled) save(options.copy(notifications = false))
            else if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else if (context.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() == true)
                save(options.copy(notifications = true))
            else permissionDenied = true
        }
        if (permissionDenied) Text(uiText(R.string.recommend_permission_denied), Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.error)
        SettingsToggle(Icons.Default.Search, uiText(R.string.recommend_share), uiText(R.string.port_recommend_share_hint), options.shareTitles) {
            if (it) dialog = "share" else save(options.copy(shareTitles = false))
        }
        SectionTitle(uiText(R.string.recommend_catalogs))
        listOf("AniList", "Shikimori", "MangaUpdates").forEach { catalog ->
            SettingsToggle(Icons.Default.Public, catalog, null, catalog in options.catalogs) {
                save(options.copy(catalogs = if (it) options.catalogs + catalog else options.catalogs - catalog))
            }
        }
        ListItem(headlineContent = { Text(uiText(R.string.home_sources)) },
            leadingContent = { dev.fuyu.app.ui.settings.SettingsIcon(Icons.Default.Extension) },
            supportingContent = { Text(options.sources.mapNotNull { name -> vm.sources.find { it.name == name }?.title }
                .sorted().joinToString(", ").ifBlank { uiText(R.string.port_sources_hint) }) },
            modifier = Modifier.clickable { dialog = "sources" })
        ListItem(headlineContent = { Text(uiText(R.string.port_excluded_genres)) },
            leadingContent = { dev.fuyu.app.ui.settings.SettingsIcon(Icons.Default.Category) },
            supportingContent = { Text(options.excludedGenres.map { genreName(it) }.sorted().joinToString(", ")
                .ifBlank { uiText(R.string.port_no_constraints) }) },
            modifier = Modifier.clickable { dialog = "genres" })
        ListItem(headlineContent = { Text(uiText(R.string.recommend_languages)) },
            leadingContent = { dev.fuyu.app.ui.settings.SettingsIcon(Icons.Default.Language) },
            supportingContent = { Text(options.languages.sorted().joinToString(", ") { sourceLanguage(it) }
                .ifBlank { uiText(R.string.port_all_languages) }) },
            modifier = Modifier.clickable { dialog = "languages" })
        ListItem(headlineContent = { Text(uiText(R.string.recommend_reset_hidden)) },
            leadingContent = { dev.fuyu.app.ui.settings.SettingsIcon(Icons.Default.Refresh) },
            modifier = Modifier.clickable { dialog = "hidden" })
        ListItem(headlineContent = { Text(uiText(R.string.port_reset_all)) },
            leadingContent = { dev.fuyu.app.ui.settings.SettingsIcon(Icons.Default.Refresh) },
            modifier = Modifier.clickable { dialog = "reset" })
        Text(uiText(R.string.port_privacy), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    when (dialog) {
        "genres" -> {
            val genres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mystery",
                "Romance", "Sci-Fi", "Slice of Life", "Supernatural", "Thriller", "Psychological")
            val choices = (genres.map(::normalizedGenre) + options.excludedGenres).distinct().map { it to genreName(it) }
            ChoiceSetDialog(uiText(R.string.port_excluded_genres), choices, options.excludedGenres, { dialog = "" }) {
                save(options.copy(excludedGenres = it))
            }
        }
        "languages" -> {
            val choices = (vm.sources.map { it.locale } + options.languages).filter { it.isNotBlank() }.distinct().sorted()
                .map { it to sourceLanguage(it) }
            ChoiceSetDialog(uiText(R.string.recommend_languages), choices, options.languages, { dialog = "" }) {
                save(options.copy(languages = it))
            }
        }
        "sources" -> SourceRecommendationDialog(vm, options.sources, { dialog = "" }) {
            save(options.copy(sources = it))
        }
        "share", "hidden", "reset" -> {
            val title = when (dialog) {
                "share" -> R.string.recommend_share
                "hidden" -> R.string.recommend_reset_hidden
                else -> R.string.port_reset_all
            }
            val hint = when (dialog) {
                "share" -> R.string.port_share_confirm
                "hidden" -> R.string.recommend_reset_hidden
                else -> R.string.port_reset_all_hint
            }
            FuyuAlertDialog(onDismissRequest = { dialog = "" }, title = { Text(uiText(title)) }, text = { Text(uiText(hint)) },
                confirmButton = { TextButton(onClick = {
                    save(when (dialog) {
                        "share" -> options.copy(shareTitles = true)
                        "hidden" -> options.copy(hidden = emptySet())
                        else -> RecommendationOptions()
                    })
                    dialog = ""
                }) { Text(uiText(R.string.action_apply)) } },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text(uiText(R.string.action_cancel)) } })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceRecommendationDialog(vm: MangaViewModel, selected: Set<String>, dismiss: () -> Unit, save: (Set<String>) -> Unit) {
    var draft by remember { mutableStateOf(selected) }
    var query by remember { mutableStateOf("") }
    FuyuDialog(onDismissRequest = dismiss, properties = androidx.compose.ui.window.DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(topBar = {
            TopAppBar(title = { Text(uiText(R.string.home_sources), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = dismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
                actions = { TextButton(onClick = { save(draft); dismiss() }) { Text(uiText(R.string.action_apply)) } })
        }) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                OutlinedTextField(query, { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(16.dp), label = { Text(uiText(R.string.action_search)) })
                LazyColumn {
                    item { TextButton(onClick = { draft = emptySet() }, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(uiText(R.string.settings_reset)) } }
                    items(vm.sources.filter { vm.sourceSelection.isEnabled(it) && it.title.contains(query, true) }.sortedBy { it.title }, key = { it.name }) { source ->
                        ListItem(headlineContent = { Text(source.title) }, supportingContent = { Text(sourceLanguage(source.locale)) },
                            leadingContent = { SourceIcon(source, vm) },
                            trailingContent = { Checkbox(source.name in draft, onCheckedChange = null) },
                            modifier = Modifier.clickable { draft = if (source.name in draft) draft - source.name else draft + source.name })
                    }
                }
            }
        }
    }
}
