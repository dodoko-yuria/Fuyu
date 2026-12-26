// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.manga.MangaScreen
import dev.fuyu.app.manga.MangaStage
import dev.fuyu.app.manga.MangaViewModel
import dev.fuyu.app.uiText
import org.koin.androidx.compose.koinViewModel

private enum class HomeTab { LIBRARY, HISTORY, SOURCES, SETTINGS }

@Composable
internal fun FuyuHome(theme: AppThemePrefs, vm: MangaViewModel = koinViewModel()) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.LIBRARY) }
    var webUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val state by vm.state.collectAsStateWithLifecycle()
    val currentUrl = webUrl
    if (currentUrl != null) {
        SourceBrowser(currentUrl) { webUrl = null }
        return
    }
    if (state.stage != MangaStage.SOURCES) {
        MangaScreen(onBack = {}, onOpenWeb = { webUrl = it }, vm = vm, root = true)
        return
    }
    val navigation: @Composable () -> Unit = { FuyuNavigation(tab) { tab = it } }
    when (tab) {
        HomeTab.LIBRARY -> FuyuLibrary(vm, navigation) { tab = HomeTab.SOURCES }
        HomeTab.HISTORY -> FuyuHistory(vm, navigation) { tab = HomeTab.SOURCES }
        HomeTab.SETTINGS -> FuyuSettings(theme, vm, navigation)
        HomeTab.SOURCES -> Scaffold(bottomBar = navigation) { pad ->
            Box(Modifier.padding(pad)) {
                MangaScreen(onBack = {}, onOpenWeb = { webUrl = it }, vm = vm, root = true)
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
            NavigationBarItem(selected = tab == selected, onClick = { onSelect(tab) },
                icon = { Icon(icon, null) }, label = { Text(uiText(tab.label)) })
        }
    }
}
