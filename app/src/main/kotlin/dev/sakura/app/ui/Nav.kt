package dev.sakura.app.ui

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.sakura.app.ui.browse.BrowseScreen
import dev.sakura.app.ui.edit.EditNovelScreen
import dev.sakura.app.ui.history.HistoryScreen
import dev.sakura.app.ui.library.LibraryScreen
import dev.sakura.app.ui.novel.NovelScreen
import dev.sakura.app.ui.plugins.PluginsScreen
import dev.sakura.app.ui.reader.ReaderScreen
import dev.sakura.app.ui.settings.AppLogScreen
import dev.sakura.app.ui.settings.AboutPage
import dev.sakura.app.ui.settings.AppearancePage
import dev.sakura.app.ui.settings.BackupPage
import dev.sakura.app.ui.settings.DownloadsPage
import dev.sakura.app.ui.settings.LibraryPage
import dev.sakura.app.ui.settings.LogsPage
import dev.sakura.app.ui.settings.ReaderAppearanceScreen
import dev.sakura.app.ui.translation.TranslationSettingsPage
import dev.sakura.app.ui.settings.SettingsScreen

private const val READER = "reader/{pluginId}/{novelPath}/{chapterPath}"

@Composable
fun SakuraNav() {
    dev.sakura.app.ui.settings.MobileDownloadPrompt()
    val nav = rememberNavController()
    val context = androidx.compose.ui.platform.LocalContext.current
    val startupPrefs = androidx.compose.runtime.remember(context) { context.getSharedPreferences("sakura_theme", android.content.Context.MODE_PRIVATE) }
    val mainRoutes = setOf("history", "library", "feed", "plugins", "settings")
    val start = androidx.compose.runtime.remember {
        val choice = startupPrefs.getString("startup", "history")
        val route = if (choice == "last") startupPrefs.getString("lastTab", "history") else choice
        route?.takeIf { it in mainRoutes } ?: "history"
    }
    androidx.compose.runtime.DisposableEffect(nav, startupPrefs) {
        val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ ->
            destination.route?.takeIf { it in mainRoutes && it != startupPrefs.getString("lastTab", null) }
                ?.let { startupPrefs.edit().putString("lastTab", it).apply() }
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }
    fun enc(s: String) = Uri.encode(s)
    fun back(entry: androidx.navigation.NavBackStackEntry) {
        if (nav.currentBackStackEntry?.id == entry.id) nav.popBackStack()
    }
    fun open(entry: androidx.navigation.NavBackStackEntry, route: String,
             options: androidx.navigation.NavOptionsBuilder.() -> Unit = {}) {
        if (nav.currentBackStackEntry?.id != entry.id) return
        nav.navigate(route) { launchSingleTop = true; options() }
    }
    // Preserve tab state without growing the root navigation stack.
    fun tab(route: String) = nav.navigate(route) {
        popUpTo(start) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    NavHost(navController = nav, startDestination = start, modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        composable("history") { e ->
            MainTabs(selected = "history", onSelect = { tab(it) }) {
                HistoryScreen(
                    onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
                    onContinue = { pid, path, ch -> open(e, "reader/${enc(pid)}/${enc(path)}/${enc(ch)}") },
                    onSources = { tab("plugins") },
                    onGlobalSearch = { open(e, "global_search") { launchSingleTop = true } },
                    onEdit = { pid, path -> open(e, "edit/${enc(pid)}/${enc(path)}") },
                    onMigrate = { pid, path -> open(e, "migration/${enc(pid)}/${enc(path)}") },
                )
            }
        }
        composable("global_search") { e ->
            dev.sakura.app.ui.search.GlobalSearchScreen(
                onBack = { back(e) },
                onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
            )
        }
        composable("library") { e ->
            MainTabs(selected = "library", onSelect = { tab(it) }) {
                LibraryScreen(
                    onBookmarks = { open(e, "bookmarks") },
                    onManageCategories = { open(e, "settings/library") { launchSingleTop = true } },
                    onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
                    onSources = { tab("plugins") },
                )
            }
        }
        composable("feed") { e ->
            MainTabs(selected = "feed", onSelect = { tab(it) }) {
                dev.sakura.app.ui.feed.FeedScreen(
                    onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
                    onSearch = { query -> open(e, "recommendation_search/${enc(query)}") },
                    onSettings = { route -> open(e, route) },
                )
            }
        }
        composable("recommendation_search/{query}") { e ->
            dev.sakura.app.ui.search.GlobalSearchScreen(
                onBack = { back(e) },
                onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
                initialQuery = e.arguments?.getString("query").orEmpty(),
            )
        }
        composable("plugins") { e ->
            MainTabs(selected = "plugins", onSelect = { tab(it) }) {
                PluginsScreen(
                    onOpen = { id -> open(e, "browse/${enc(id)}") },
                    onLogin = { id, url -> open(e, "login/${enc(id)}/${enc(url)}") },
                    onManga = { open(e, "manga") },
                )
            }
        }
        composable("manga") { e ->
            dev.sakura.app.manga.MangaScreen(
                onBack = { back(e) },
                onOpenWeb = { url -> open(e, "web/${enc(url)}") },
            )
        }
        composable("bookmarks") { e ->
            dev.sakura.app.ui.library.BookmarksScreen(
                onBack = { back(e) },
                onOpen = { pid, path, chapter -> open(e, "reader/${enc(pid)}/${enc(path)}/${enc(chapter)}") },
            )
        }
        composable("settings") { e ->
            MainTabs(selected = "settings", onSelect = { tab(it) }) {
                SettingsScreen(onOpen = { route -> open(e, route) })
            }
        }
        composable("settings/updates") { e -> dev.sakura.app.ui.feed.UpdateSettingsPage { back(e) } }
        composable("settings/recommendations") { e -> dev.sakura.app.ui.feed.RecommendationSettingsPage { back(e) } }
        composable("settings/appearance") { e -> AppearancePage(onBack = { back(e) }) }
        composable(
            "settings/library",
            enterTransition = { androidx.compose.animation.EnterTransition.None },
            exitTransition = { androidx.compose.animation.ExitTransition.None },
            popEnterTransition = { androidx.compose.animation.EnterTransition.None },
            popExitTransition = { androidx.compose.animation.ExitTransition.None },
        ) { e -> LibraryPage(onBack = { back(e) }) }
        composable("settings/translation") { e -> TranslationSettingsPage(onBack = { back(e) }) }
        composable("settings/backup") { e -> BackupPage(onBack = { back(e) }) }
        composable("settings/about") { e -> AboutPage(onBack = { back(e) }) }
        composable("settings/downloads") { e -> dev.sakura.app.ui.settings.DownloadQueuePage(onBack = { back(e) }) }
        composable("settings/statistics") { e -> dev.sakura.app.ui.settings.ReadingStatsPage(onBack = { back(e) }) }
        composable("settings/network") { e -> dev.sakura.app.ui.settings.NetworkPage { back(e) } }
        composable("settings/storage") { e ->
            DownloadsPage(
                onBack = { back(e) },
                onNovel = { pid, path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
            )
        }
        composable("settings/logs") { e ->
            LogsPage(
                onBack = { back(e) },
                onAppLog = { open(e, "applog") },
                onNetLog = { open(e, "netlog") },
                onCrashLog = { open(e, "crashlog") },
            )
        }
        composable("crashlog") { e -> dev.sakura.app.ui.settings.CrashLogScreen { back(e) } }
        composable("applog") { e -> AppLogScreen(onBack = { back(e) }) }
        composable("settings/reader") { e -> ReaderAppearanceScreen(onBack = { back(e) }) }
        composable("browse/{pluginId}") { e ->
            val pid = e.arguments?.getString("pluginId").orEmpty()
            BrowseScreen(
                onBack = { back(e) },
                onNovel = { path -> open(e, "novel/${enc(pid)}/${enc(path)}") },
                onChallenge = { open(e, "challenge") },
            )
        }
        composable("novel/{pluginId}/{path}") { e ->
            val pid = e.arguments?.getString("pluginId").orEmpty()
            val path = e.arguments?.getString("path").orEmpty()
            NovelScreen(
                onBack = { back(e) },
                onChapter = { ch -> open(e, "reader/${enc(pid)}/${enc(path)}/${enc(ch)}") },
                onEdit = { open(e, "edit/${enc(pid)}/${enc(path)}") },
                onMigrate = { open(e, "migration/${enc(pid)}/${enc(path)}") },
                onWeb = { url -> open(e, "web/${enc(url)}") },
                onChallenge = { open(e, "challenge") },
                onImported = { id -> open(e, "novel/${enc(dev.sakura.plugin.LocalNovelSource.ID)}/${enc(id)}") },
            )
        }
        composable("migration/{pluginId}/{path}") { e ->
            val pid = e.arguments?.getString("pluginId").orEmpty()
            val path = e.arguments?.getString("path").orEmpty()
            dev.sakura.app.ui.novel.SourceMigrationScreen(pid, path,
                onBack = { back(e) },
                onDone = { targetId, targetPath ->
                    open(e, "novel/${enc(targetId)}/${enc(targetPath)}") { popUpTo("migration/{pluginId}/{path}") { inclusive = true } }
                })
        }
        composable("edit/{pluginId}/{path}") { e -> EditNovelScreen(onClose = { back(e) }) }
        composable("login/{pluginId}/{url}") { e ->
            WebViewScreen(
                pageUrl = e.arguments?.getString("url").orEmpty(),
                onBack = { back(e) },
                loginPluginId = e.arguments?.getString("pluginId"),
            )
        }
        composable("web/{url}") { e ->
            WebViewScreen(pageUrl = e.arguments?.getString("url").orEmpty(), onBack = { back(e) })
        }
        composable("netlog") { e -> NetworkLogScreen(onBack = { back(e) }) }
        composable("challenge") { e -> ChallengeScreen(onDone = { back(e) }) }
        composable(READER) { e ->
            val pid = e.arguments?.getString("pluginId").orEmpty()
            val novel = e.arguments?.getString("novelPath").orEmpty()
            ReaderScreen(
                onBack = { back(e) },
                onWeb = { url -> open(e, "web/${enc(url)}") },
                onSettings = { open(e, "settings/reader") },
                onChallenge = { open(e, "challenge") },
                onOpenChapter = { ch ->
                    open(e, "reader/${enc(pid)}/${enc(novel)}/${enc(ch)}") {
                        popUpTo(READER) { inclusive = true }
                    }
                },
            )
        }
    }
}

/** Bottom navigation for the five root destinations. */
@Composable
private fun MainTabs(selected: String, onSelect: (String) -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        bottomBar = {
            val prefs: dev.sakura.app.data.AppThemePrefs = koinInject()
            val order by prefs.tabs.collectAsStateWithLifecycle()
            NavigationBar {
                order.forEach { route ->
                    val (icon, label) = when (route) {
                        "history" -> Icons.Default.History to R.string.ui_109
                        "library" -> Icons.Default.Favorite to R.string.ui_205
                        "feed" -> Icons.Default.Newspaper to R.string.feed_title
                        "plugins" -> Icons.Default.LibraryBooks to R.string.ui_292
                        else -> Icons.Default.Settings to R.string.ui_192
                    }
                    NavigationBarItem(selected = selected == route, onClick = { onSelect(route) },
                        icon = { Icon(icon, null) }, label = { Text(uiText(label)) })
                }
            }
        },
    ) { pad ->
        // Consume insets once; nested scaffolds must not apply them again.
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) { content() }
    }
}
