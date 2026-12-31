// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaScreen
import dev.fuyu.app.manga.MangaStage
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.manga.ShortcutTarget
import dev.fuyu.app.uiText
import org.koin.androidx.compose.koinViewModel

private val routes = setOf("history", "library", "feed", "plugins", "settings")

@Composable
internal fun FuyuHome(theme: AppThemePrefs, incoming: dev.fuyu.app.IncomingAction? = null,
    decorationVisible: Boolean = true, onHandled: (Long) -> Unit = {}, vm: MangaViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val palette by theme.palette.collectAsStateWithLifecycle()
    WinterDecorationHost(palette, reader = state.stage == MangaStage.READER, visible = decorationVisible) {
        FuyuHomeContent(theme, incoming, onHandled, vm)
    }
    // Register after the active screen so Back cancels a pending title before its own navigation.
    BackHandler(enabled = state.pendingDetails) { vm.cancelDetailsCheck() }
}

@Composable
private fun FuyuHomeContent(theme: AppThemePrefs, incoming: dev.fuyu.app.IncomingAction?,
    onHandled: (Long) -> Unit, vm: MangaViewModel) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fuyu_theme", 0) }
    var tab by rememberSaveable {
        val choice = prefs.getString("startup", "history")
        val start = if (choice == "last") prefs.getString("lastTab", "history") else choice
        mutableStateOf(start?.takeIf { it in routes } ?: "history")
    }
    var onboarding by rememberSaveable { mutableStateOf(shouldShowOnboarding(context)) }
    var overlay by rememberSaveable { mutableStateOf<String?>(null) }
    var initialSearch by rememberSaveable { mutableStateOf<String?>(null) }
    var webUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var webSource by rememberSaveable { mutableStateOf<String?>(null) }
    var webDomain by rememberSaveable { mutableStateOf<String?>(null) }
    fun openWeb(url: String, source: org.koitharu.kotatsu.parsers.model.ParserMangaSource? = null) {
        webSource = source?.name
        webDomain = source?.let { runCatching { vm.sourceDomain(it) }.getOrNull() }
        webUrl = url
    }
    var linkError by remember { mutableStateOf(false) }
    var pendingShortcut by remember { mutableStateOf<Pair<String, ShortcutTarget>?>(null) }
    var updateRequest by rememberSaveable { mutableIntStateOf(0) }
    val holder = rememberSaveableStateHolder()
    val discovery = remember { DiscoveryCache() }
    fun closeOverlay() {
        vm.cancelDetailsCheck()
        overlay?.let { holder.removeState("overlay:$it") }
        if (overlay == "search") { discovery.clearSearch(); initialSearch = null }
        overlay = null
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val fallback by vm.bookmarkFallback.collectAsStateWithLifecycle()
    if (!onboarding && incoming == null && state.stage == MangaStage.SOURCES && overlay == null && webUrl == null) {
        NewSourcesPrompt(vm)
    }
    if (fallback != null) FuyuAlertDialog(onDismissRequest = { vm.answerBookmarkFallback(false) },
        title = { Text(uiText(R.string.fuyu_bookmark_page_missing)) },
        text = { Text(uiText(R.string.fuyu_bookmark_open_start_hint)) },
        confirmButton = { TextButton(onClick = { vm.answerBookmarkFallback(true) }) { Text(uiText(R.string.fuyu_open_chapter_start)) } },
        dismissButton = { TextButton(onClick = { vm.answerBookmarkFallback(false) }) { Text(uiText(R.string.action_cancel)) } })
    val pendingDownloads by vm.pendingDownloads.collectAsStateWithLifecycle()
    if (pendingDownloads.isNotEmpty()) {
        FuyuAlertDialog(onDismissRequest = vm::dismissPendingDownloads,
            title = { Text(uiText(R.string.download_network_policy)) },
            text = { Text(uiText(R.string.download_mobile_prompt)) },
            confirmButton = { TextButton(onClick = vm::confirmPendingDownloads) { Text(uiText(R.string.network_save)) } },
            dismissButton = { TextButton(onClick = vm::dismissPendingDownloads) { Text(uiText(R.string.action_cancel)) } })
    }
    fun select(route: String) {
        vm.cancelDetailsCheck()
        tab = route
        prefs.edit().putString("lastTab", route).apply()
    }
    fun openShortcut(target: ShortcutTarget) {
        while (vm.back()) Unit
        closeOverlay(); webUrl = null
        if (target.type == "source") {
            val source = vm.sources.find { it.name == target.source }
            if (source == null) linkError = true else vm.openSource(source)
        } else {
            val entry = target.entry
            if (entry == null || !(if (target.type == "recent") vm.continueSaved(entry) else vm.openSaved(entry))) linkError = true
        }
    }
    LaunchedEffect(incoming?.id) {
        val action = incoming ?: return@LaunchedEffect
        onboarding = false
        if (action.recommendationId != null) {
            val offer = vm.takeRecommendation(action.recommendationId)
            if (offer == null) linkError = true else {
                while (vm.back()) Unit
                closeOverlay(); webUrl = null
                val entry = offer.entry
                if (entry != null) { if (!vm.openSaved(entry)) linkError = true }
                else { initialSearch = offer.title; overlay = "search" }
            }
        } else if (action.shortcutId != null) {
            val target = vm.shortcutTarget(action.shortcutId)
            if (target == null) linkError = true
            else if (target.source != dev.fuyu.app.manga.LocalMangaSource.name &&
                target.source !in vm.sourceSelection.enabled.value) pendingShortcut = action.shortcutId to target
            else openShortcut(target)
        } else if (action.updates) {
            while (vm.back()) Unit
            closeOverlay(); webUrl = null; select("feed"); updateRequest++
        } else if (action.widgetSource != null && action.widgetId != null) {
            val entry = vm.entries.value.find { it.source == action.widgetSource && it.id == action.widgetId }
            while (vm.back()) Unit
            closeOverlay(); webUrl = null
            if (entry == null || !(if (action.resume) vm.continueSaved(entry) else vm.openSaved(entry))) linkError = true
        } else if (action.fileUri != null) {
            vm.importLocalArchive(android.net.Uri.parse(action.fileUri))
        } else if (action.url != null) {
            try {
                val manga = vm.resolveLink(action.url)
                if (manga != null) {
                    while (vm.back()) Unit
                    closeOverlay(); webUrl = null; vm.openExternal(manga)
                } else linkError = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { linkError = true }
        }
        onHandled(action.id)
    }
    if (linkError) FuyuAlertDialog(onDismissRequest = { linkError = false },
        title = { Text(uiText(R.string.link_unresolved)) },
        confirmButton = { TextButton(onClick = { linkError = false }) { Text(uiText(R.string.action_close)) } })
    pendingShortcut?.let { (id, target) ->
        FuyuAlertDialog(onDismissRequest = { pendingShortcut = null }, title = { Text(uiText(R.string.kt_enable_source)) },
            text = { Text(vm.sources.find { it.name == target.source }?.title ?: target.source) },
            confirmButton = { TextButton(onClick = {
                pendingShortcut = null
                val checked = vm.shortcutTarget(id)
                if (checked == null) linkError = true else {
                    vm.sourceSelection.enableInCurrentProfile(setOf(checked.source)); openShortcut(checked)
                }
            }) { Text(uiText(R.string.kt_enable_source)) } },
            dismissButton = { TextButton(onClick = { pendingShortcut = null }) { Text(uiText(R.string.action_cancel)) } })
    }
    if (onboarding) {
        SuppressWinterDecoration()
        FuyuOnboarding(theme, vm) {
            context.getSharedPreferences("fuyu_onboarding", 0).edit().putBoolean("finished", true).apply()
            onboarding = false
        }
        return
    }
    webUrl?.let { url ->
        SuppressWinterDecoration()
        val scope = webSource?.let { source -> webDomain?.let { dev.fuyu.app.manga.SourceBrowserScope(source, it) } }
        SourceBrowser(url, scope) { vm.browserClosed { webUrl = null; webSource = null; webDomain = null } }
        return
    }
    if (state.stage != MangaStage.SOURCES) {
        MangaScreen(onBack = {}, onOpenWeb = {
            openWeb(it, (state.manga?.source as? org.koitharu.kotatsu.parsers.model.ParserMangaSource) ?: state.source)
        }, vm = vm)
        return
    }
    if (overlay != null) {
        BackHandler { closeOverlay() }
        holder.SaveableStateProvider("overlay:${overlay}") {
            when (overlay) {
                "bookmarks" -> FuyuBookmarks(vm, ::closeOverlay)
                "search" -> FuyuGlobalSearch(vm, discovery, initialSearch, ::closeOverlay)
            }
        }
        return
    }
    val root: @Composable (content: @Composable () -> Unit) -> Unit = { content -> MainTabs(tab, theme, ::select, content) }
    holder.SaveableStateProvider(tab) {
        when (tab) {
            "history" -> FuyuHistory(vm, root, onSources = { select("plugins") }, onGlobalSearch = { overlay = "search" })
            "library" -> FuyuLibrary(vm, root, onSources = { select("plugins") }, onBookmarks = { overlay = "bookmarks" })
            "feed" -> FuyuFeed(vm, discovery, root, updateRequest = updateRequest, onSearch = { overlay = "search" },
                onSearchTitle = { initialSearch = it; overlay = "search" })
            "plugins" -> FuyuSources(vm, root, onGlobalSearch = { overlay = "search" },
                onOpenSourceWeb = { source, url -> openWeb(url, source) })
        else -> FuyuSettings(theme, vm, root)
        }
    }
}

/** Root navigation follows Sakura's configurable five-tab layout. */
@Composable
private fun MainTabs(selected: String, prefs: AppThemePrefs, onSelect: (String) -> Unit, content: @Composable () -> Unit) {
    val order by prefs.tabs.collectAsStateWithLifecycle()
    Scaffold(bottomBar = { NavigationBar {
        order.forEach { route ->
            val (icon, label) = when (route) {
                "history" -> Icons.Default.History to R.string.ui_109
                "library" -> Icons.Default.Favorite to R.string.ui_205
                "feed" -> Icons.Default.Newspaper to R.string.feed_title
                "plugins" -> Icons.Default.LibraryBooks to R.string.home_sources
                else -> Icons.Default.Settings to R.string.home_settings
            }
            NavigationBarItem(selected = selected == route, onClick = { onSelect(route) },
                icon = { Icon(icon, null) }, label = { Text(uiText(label)) })
        }
    } }) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) { content() }
    }
}
