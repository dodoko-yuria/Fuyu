package dev.fuyu.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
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
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import coil3.compose.AsyncImage
import dev.fuyu.app.reader.MangaReader
import dev.fuyu.app.source.MangaServices
import dev.fuyu.app.source.SourceBrowserRequired
import dev.sakura.app.R
import dev.sakura.app.data.AppThemePrefs
import dev.sakura.app.data.CategoryRepository
import dev.sakura.app.data.libraryKey
import dev.sakura.app.ui.settings.AppearanceSection
import dev.sakura.app.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.koin.core.context.GlobalContext
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.File

private val routes = listOf("history", "library", "feed", "plugins", "settings")

private fun titleFor(route: String): Int = when (route) {
    "history" -> R.string.manga_history
    "library" -> R.string.manga_library
    "feed" -> R.string.manga_catalog
    "plugins" -> R.string.manga_sources
    else -> R.string.manga_settings
}

private fun detailsRoute(source: String, path: String) =
    "details/" + Uri.encode(source) + "/" + Uri.encode(path)

private fun readerRoute(source: String, path: String, chapter: Long) =
    "reader/" + Uri.encode(source) + "/" + Uri.encode(path) + "/" + chapter

@Composable
fun MangaApp(theme: AppThemePrefs) {
    val context = LocalContext.current
    val services = remember { MangaServices.get(context) }
    val categories = remember { GlobalContext.get().get<CategoryRepository>() }
    val prefs = remember { context.getSharedPreferences("sakura_theme", Context.MODE_PRIVATE) }
    val sourcePrefs = remember { context.getSharedPreferences("fuyu_sources", Context.MODE_PRIVATE) }
    val start = remember {
        val choice = prefs.getString("startup", "history")
        (if (choice == "last") prefs.getString("lastTab", "history") else choice)
            ?.takeIf { it in routes } ?: "history"
    }
    val nav = rememberNavController()
    fun open(manga: Manga) {
        services.save(manga)
        nav.navigate(detailsRoute(manga.source.name, manga.url))
    }
    fun openSource(source: String) {
        sourcePrefs.edit().putString("selected", source).apply()
        nav.navigate("catalog/" + Uri.encode(source))
    }
    fun tab(route: String) {
        nav.navigate(route) {
            popUpTo(start) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    NavHost(navController = nav, startDestination = start) {
        routes.forEach { route ->
            composable(route) {
                LaunchedEffect(route) { prefs.edit().putString("lastTab", route).apply() }
                MainTabs(route, theme, ::tab) {
                    when (route) {
                        "history" -> HistoryPane(services, onOpen = ::open, onRead = { m, c ->
                            services.save(m)
                            nav.navigate(readerRoute(m.source.name, m.url, c))
                        }, onSources = { tab("plugins") })
                        "library" -> LibraryPane(services, categories, ::open) { tab("plugins") }
                        "feed" -> {
                            val selected = sourcePrefs.getString("selected", null)
                            if (selected == null || services.source(selected) == null) {
                                SourcesPane(services, onOpen = ::openSource, onSettings = {
                                    nav.navigate("source-settings/" + Uri.encode(it))
                                })
                            } else {
                                CatalogPane(services, selected, ::open) { tab("plugins") }
                            }
                        }
                        "plugins" -> SourcesPane(services, onOpen = ::openSource, onSettings = {
                            nav.navigate("source-settings/" + Uri.encode(it))
                        })
                        else -> SettingsPane(theme)
                    }
                }
            }
        }
        composable("catalog/{source}") { entry ->
            val source = entry.arguments?.getString("source").orEmpty()
            PageScaffold(uiText(R.string.manga_catalog), { nav.popBackStack() }) {
                CatalogPane(services, source, ::open) { nav.navigate("plugins") }
            }
        }
        composable("source-settings/{source}") { entry ->
            SourceSettings(services, entry.arguments?.getString("source").orEmpty()) { nav.popBackStack() }
        }
        val args = listOf(navArgument("source") { type = NavType.StringType },
            navArgument("path") { type = NavType.StringType })
        composable("details/{source}/{path}", arguments = args) { entry ->
            val source = entry.arguments?.getString("source").orEmpty()
            val path = entry.arguments?.getString("path").orEmpty()
            DetailsPane(services, categories, source, path, { nav.popBackStack() }) { chapter ->
                nav.navigate(readerRoute(source, path, chapter))
            }
        }
        composable("reader/{source}/{path}/{chapter}", arguments = args + navArgument("chapter") { type = NavType.LongType }) { entry ->
            val source = entry.arguments?.getString("source").orEmpty()
            val path = entry.arguments?.getString("path").orEmpty()
            val chapter = entry.arguments?.getLong("chapter") ?: 0L
            MangaReader(services, source, path, chapter, onBack = { nav.popBackStack() }, onChapter = { next ->
                nav.navigate(readerRoute(source, path, next)) {
                    popUpTo("reader/{source}/{path}/{chapter}") { inclusive = true }
                }
            })
        }
    }
}

@Composable
private fun MainTabs(route: String, theme: AppThemePrefs, select: (String) -> Unit, content: @Composable () -> Unit) {
    val order by theme.tabs.collectAsStateWithLifecycle()
    Scaffold(bottomBar = {
        NavigationBar {
            order.forEach { tab ->
                val icon = when (tab) {
                    "history" -> Icons.Default.History
                    "library" -> Icons.Default.Favorite
                    "feed" -> Icons.Default.Newspaper
                    "plugins" -> Icons.Default.LibraryBooks
                    else -> Icons.Default.Settings
                }
                NavigationBarItem(selected = tab == route, onClick = { select(tab) },
                    icon = { Icon(icon, null) }, label = { Text(uiText(titleFor(tab)), maxLines = 1) })
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageScaffold(title: String, back: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.ui_092)) } })
    }, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Heading(title: String, action: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text(title) }, actions = action)
}

@Composable
private fun Empty(message: String = uiText(R.string.manga_empty), action: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) Button(onClick = action) { Text(uiText(R.string.manga_choose_source)) }
        }
    }
}

@Composable
private fun ErrorPane(browser: SourceBrowserRequired? = null, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(uiText(R.string.manga_error))
        if (browser != null) SourceBrowserButton(browser, retry)
        TextButton(onClick = retry) { Text(uiText(R.string.manga_retry)) }
    }
}

@Composable
private fun SourcesPane(services: MangaServices, onOpen: (String) -> Unit, onSettings: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var broken by rememberSaveable { mutableStateOf(false) }
    val sources = remember(services, query, broken) {
        services.parsers.parsers.sources.filter {
            (broken || !it.isBroken) && (it.title.contains(query, true) || it.locale.contains(query, true))
        }.sortedWith(compareBy<ParserMangaSource> { it.locale != "ru" }.thenBy { it.title.lowercase() })
    }
    Column(Modifier.fillMaxSize()) {
        Heading(uiText(R.string.manga_sources))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true, placeholder = { Text(uiText(R.string.manga_search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) })
        Row(Modifier.fillMaxWidth().clickable { broken = !broken }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(uiText(R.string.manga_broken), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(broken, { broken = it })
        }
        LazyColumn {
            items(sources, key = { it.name }) { source ->
                ListItem(headlineContent = { Text(source.title) }, supportingContent = { Text(source.locale) },
                    trailingContent = {
                        IconButton(onClick = { onSettings(source.name) }) {
                            Icon(Icons.Default.Settings, uiText(R.string.manga_source_settings))
                        }
                    }, modifier = Modifier.clickable { onOpen(source.name) })
            }
        }
    }
}

@Composable
private fun CatalogPane(services: MangaServices, source: String, onOpen: (Manga) -> Unit, onSources: () -> Unit) {
    var query by rememberSaveable(source) { mutableStateOf("") }
    var offset by remember(source, query) { mutableIntStateOf(0) }
    var results by remember(source, query) { mutableStateOf<List<Manga>>(emptyList()) }
    var loading by remember(source, query) { mutableStateOf(true) }
    var error by remember(source, query) { mutableStateOf(false) }
    var browser by remember(source, query) { mutableStateOf<SourceBrowserRequired?>(null) }
    var end by remember(source, query) { mutableStateOf(false) }
    var retry by remember(source, query) { mutableIntStateOf(0) }
    LaunchedEffect(source, query, offset, retry) {
        loading = true
        error = false
        browser = null
        if (offset == 0) delay(350)
        try {
            val page = services.catalog(source, query, offset)
            results = (results + page).distinctBy { services.key(it) }
            end = page.isEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceBrowserRequired) {
            browser = e
            error = true
        } catch (e: Exception) {
            error = true
        } finally {
            loading = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Heading(services.source(source)?.title ?: uiText(R.string.manga_catalog)) {
            IconButton(onClick = onSources) { Icon(Icons.Default.Public, uiText(R.string.manga_change_source)) }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            singleLine = true, placeholder = { Text(uiText(R.string.manga_search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) })
        MangaGrid(results, services, onOpen, Modifier.weight(1f))
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            error -> ErrorPane(browser) { retry++ }
            end && results.isEmpty() -> Text(uiText(R.string.manga_empty), Modifier.padding(16.dp))
            !end -> TextButton(onClick = { offset = results.size.coerceAtLeast(offset + 1) },
                modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(uiText(R.string.manga_more)) }
        }
    }
}

@Composable
private fun MangaGrid(manga: List<Manga>, services: MangaServices, open: (Manga) -> Unit, modifier: Modifier = Modifier) {
    LazyVerticalGrid(columns = GridCells.Adaptive(130.dp), modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(manga, key = { services.key(it) }) { item ->
            Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { open(item) }) {
                Cover(services, item, Modifier.fillMaxWidth().aspectRatio(0.70f))
                Text(item.title, Modifier.padding(6.dp), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun Cover(services: MangaServices, manga: Manga, modifier: Modifier = Modifier) {
    val url = manga.coverUrl
    val file by produceState<File?>(null, manga.source.name, url) {
        value = null
        if (url != null) {
            try { value = services.imageFile(manga.source.name, url) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        if (file != null) AsyncImage(file, manga.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.MenuBook, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HistoryPane(services: MangaServices, onOpen: (Manga) -> Unit, onRead: (Manga, Long) -> Unit, onSources: () -> Unit) {
    val history by services.history.state.collectAsStateWithLifecycle()
    val entries = remember(history) { history.mapNotNull { item ->
        services.get(item.pluginId, item.path)?.let { it to item.chapterPath.toLongOrNull() }
    } }
    Column(Modifier.fillMaxSize()) {
        Heading(uiText(R.string.manga_history))
        if (entries.isEmpty()) Empty(action = onSources)
        else LazyColumn {
            items(entries, key = { services.key(it.first) }) { (manga, chapter) ->
                MangaRow(services, manga, { onOpen(manga) }) {
                    if (chapter != null) onRead(manga, chapter) else onOpen(manga)
                }
            }
        }
    }
}

@Composable
private fun LibraryPane(services: MangaServices, categories: CategoryRepository, onOpen: (Manga) -> Unit, onSources: () -> Unit) {
    val library by services.library.state.collectAsStateWithLifecycle()
    val categoryState by categories.state.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf("") }
    var add by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val manga = remember(library, categoryState, selected) {
        library.items.filter { selected.isEmpty() || selected in categoryState.membership(libraryKey(it.pluginId, it.path)) }
            .mapNotNull { services.get(it.pluginId, it.path) }
    }
    Column(Modifier.fillMaxSize()) {
        Heading(uiText(R.string.manga_library)) {
            IconButton(onClick = { name = ""; add = true }) { Icon(Icons.Default.Add, uiText(R.string.manga_add_category)) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected.isEmpty(), { selected = "" }, label = { Text(uiText(R.string.ui_205)) })
            categoryState.categories.filterNot { it.system }.forEach {
                FilterChip(selected == it.id, { selected = it.id }, label = { Text(it.name) })
            }
        }
        if (manga.isEmpty()) Empty(action = onSources) else MangaGrid(manga, services, onOpen, Modifier.fillMaxSize())
    }
    if (add) AlertDialog(onDismissRequest = { add = false }, title = { Text(uiText(R.string.manga_add_category)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { categories.add(name); add = false }) { Text(uiText(R.string.manga_save)) } },
        dismissButton = { TextButton(onClick = { add = false }) { Text(uiText(R.string.manga_cancel)) } })
}

@Composable
private fun MangaRow(services: MangaServices, manga: Manga, onOpen: () -> Unit, onRead: () -> Unit) {
    ListItem(headlineContent = { Text(manga.title) }, supportingContent = { Text(services.source(manga.source.name)?.title.orEmpty()) },
        leadingContent = { Cover(services, manga, Modifier.size(48.dp, 68.dp)) },
        trailingContent = { IconButton(onClick = onRead) { Icon(Icons.Default.PlayArrow, uiText(R.string.manga_continue)) } },
        modifier = Modifier.clickable(onClick = onOpen))
}

@Composable
private fun DetailsPane(services: MangaServices, categories: CategoryRepository, source: String, path: String,
    back: () -> Unit, onRead: (Long) -> Unit) {
    var manga by remember(source, path) { mutableStateOf(services.get(source, path)) }
    var error by remember(source, path) { mutableStateOf(false) }
    var browser by remember(source, path) { mutableStateOf<SourceBrowserRequired?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var chooseCategory by remember { mutableStateOf(false) }
    val library by services.library.state.collectAsStateWithLifecycle()
    val categoryState by categories.state.collectAsStateWithLifecycle()
    LaunchedEffect(source, path, retry) {
        val current = manga ?: return@LaunchedEffect
        error = false
        browser = null
        try { manga = services.details(current) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceBrowserRequired) { browser = e; error = true }
        catch (_: Exception) { error = true }
    }
    PageScaffold(manga?.title ?: uiText(R.string.manga_chapters), back) { padding ->
        val item = manga
        if (item == null) {
            Box(Modifier.padding(padding)) { ErrorPane { retry++ } }
        } else LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Cover(services, item, Modifier.size(110.dp, 158.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleLarge)
                        Text(services.source(source)?.title.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        val inLibrary = library.items.any { it.pluginId == source && it.path == path }
                        FilledTonalButton(onClick = { services.toggleLibrary(item) }) {
                            Text(uiText(if (inLibrary) R.string.manga_remove else R.string.manga_add))
                        }
                        if (inLibrary) TextButton(onClick = { chooseCategory = true }) { Text(uiText(R.string.manga_categories)) }
                    }
                }
            }
            if (!item.description.isNullOrBlank()) item {
                Text(android.text.Html.fromHtml(item.description, android.text.Html.FROM_HTML_MODE_COMPACT).toString())
            }
            if (error) item { ErrorPane(browser) { retry++ } }
            val chapters = item.chapters.orEmpty()
            if (chapters.isNotEmpty()) item {
                val last = library.progress[libraryKey(source, path)]?.chapterPath?.toLongOrNull()
                Button(onClick = { onRead(chapters.find { it.id == last }?.id ?: chapters.first().id) }) {
                    Text(uiText(R.string.manga_continue))
                }
            }
            item { Text(uiText(R.string.manga_chapters), style = MaterialTheme.typography.titleMedium) }
            if (chapters.isEmpty()) item { Text(uiText(R.string.manga_no_chapters)) }
            val read = library.read[libraryKey(source, path)].orEmpty()
            items(chapters.asReversed(), key = { it.id }) { chapter ->
                ListItem(headlineContent = { Text(chapterLabel(chapter)) },
                    supportingContent = if (chapter.id.toString() in read) ({ Text(uiText(R.string.manga_read)) }) else null,
                    modifier = Modifier.clickable { onRead(chapter.id) })
            }
        }
    }
    if (chooseCategory) {
        val key = libraryKey(source, path)
        val current = categoryState.assign[key].orEmpty()
        AlertDialog(onDismissRequest = { chooseCategory = false }, title = { Text(uiText(R.string.manga_categories)) },
            text = { Column {
                categoryState.categories.filterNot { it.system }.forEach { category ->
                    val checked = category.id in current
                    Row(Modifier.fillMaxWidth().clickable {
                        categories.applyMembership(listOf(key), mapOf(category.id to !checked))
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, null)
                        Text(category.name, Modifier.padding(8.dp))
                    }
                }
            } }, confirmButton = { TextButton(onClick = { chooseCategory = false }) { Text(uiText(R.string.manga_close)) } })
    }
}

internal fun chapterLabel(chapter: MangaChapter): String =
    chapter.title?.takeIf { it.isNotBlank() } ?: uiText(R.string.manga_chapter, chapter.numberString() ?: chapter.id.toString())

@Composable
private fun SettingsPane(theme: AppThemePrefs) {
    var mode by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Heading(uiText(R.string.manga_settings))
        Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            AppearanceSection(theme)
            ListItem(headlineContent = { Text(uiText(R.string.manga_mode)) },
                leadingContent = { Icon(Icons.Default.MenuBook, null) },
                modifier = Modifier.clickable { mode = true })
            ListItem(headlineContent = { Text(uiText(R.string.manga_about)) },
                supportingContent = { Text(uiText(R.string.manga_license)) })
        }
    }
    if (mode) dev.fuyu.app.reader.ReaderModeDialog { mode = false }
}
