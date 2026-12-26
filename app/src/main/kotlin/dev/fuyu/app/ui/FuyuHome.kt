package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaCover
import dev.fuyu.app.manga.MangaScreen
import dev.fuyu.app.manga.MangaStage
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

private enum class HomeTab { LIBRARY, HISTORY, SOURCES, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuyuHome(theme: AppThemePrefs, vm: MangaViewModel = koinViewModel()) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.LIBRARY) }
    var webUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val currentUrl = webUrl
    if (currentUrl != null) {
        SourceBrowser(currentUrl) { webUrl = null }
        return
    }
    if (state.stage != MangaStage.SOURCES) {
        MangaScreen(onBack = {}, onOpenWeb = { webUrl = it }, vm = vm, root = true)
        return
    }
    if (tab == HomeTab.SOURCES) {
        Scaffold(bottomBar = { FuyuNavigation(tab) { tab = it } }) { padding ->
            Box(Modifier.padding(padding)) {
                MangaScreen(onBack = {}, onOpenWeb = { webUrl = it }, vm = vm, root = true)
            }
        }
        return
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(uiText(tab.label)) }) },
        bottomBar = { FuyuNavigation(tab) { tab = it } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                HomeTab.LIBRARY, HomeTab.HISTORY -> {
                    val entries by vm.entries.collectAsStateWithLifecycle()
                    val library = tab == HomeTab.LIBRARY
                    val visible = remember(entries, library) {
                        if (library) entries.filter { it.favorite }.sortedBy { it.title.lowercase() }
                        else entries.filter { it.lastRead > 0 }.sortedByDescending { it.lastRead }
                    }
                    if (visible.isEmpty()) {
                        Column(
                            Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(uiText(if (library) R.string.library_empty else R.string.history_empty))
                            Button(onClick = { tab = HomeTab.SOURCES }) { Text(uiText(R.string.open_sources)) }
                        }
                    } else LazyColumn(Modifier.fillMaxSize()) {
                        items(visible, key = { it.key }) { entry ->
                            val manga = remember(entry) { vm.restore(entry) }
                            ListItem(
                                headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(entry.authors.joinToString().ifBlank { entry.source }) },
                                leadingContent = {
                                    if (manga != null) MangaCover(manga, vm.coverLoader, Modifier.size(60.dp, 85.dp))
                                },
                                modifier = Modifier.clickable {
                                    if (!vm.openSaved(entry)) {
                                        scope.launch { snackbar.showSnackbar(uiText(R.string.saved_source_missing)) }
                                    }
                                },
                            )
                        }
                    }
                }
                HomeTab.SETTINGS -> FuyuSettings(theme, vm)
                HomeTab.SOURCES -> Unit
            }
        }
    }
}

private val HomeTab.label: Int get() = when (this) {
    HomeTab.LIBRARY -> R.string.home_library
    HomeTab.HISTORY -> R.string.home_history
    HomeTab.SOURCES -> R.string.home_sources
    HomeTab.SETTINGS -> R.string.home_settings
}

@Composable
private fun FuyuNavigation(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    NavigationBar {
        HomeTab.entries.forEach { tab ->
            val icon = when (tab) {
                HomeTab.LIBRARY -> Icons.Default.Favorite
                HomeTab.HISTORY -> Icons.Default.History
                HomeTab.SOURCES -> Icons.AutoMirrored.Filled.LibraryBooks
                HomeTab.SETTINGS -> Icons.Default.Settings
            }
            NavigationBarItem(
                selected = tab == selected, onClick = { onSelect(tab) },
                icon = { Icon(icon, null) }, label = { Text(uiText(tab.label)) },
            )
        }
    }
}
