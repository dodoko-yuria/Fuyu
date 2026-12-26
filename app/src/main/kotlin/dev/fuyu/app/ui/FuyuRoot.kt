package dev.fuyu.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.domain.navigation.MainTabIds
import dev.fuyu.app.domain.navigation.NavigationRules
import dev.fuyu.app.ui.library.LibraryScreen
import dev.fuyu.app.ui.model.LibraryViewModel
import dev.fuyu.app.ui.model.MainViewModel
import dev.fuyu.app.ui.model.SettingsViewModel
import dev.fuyu.app.ui.settings.SettingsScreen
import org.koin.androidx.compose.koinViewModel

@Composable
fun FuyuRoot(
    mainViewModel: MainViewModel = koinViewModel(),
    libraryViewModel: LibraryViewModel = koinViewModel(),
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val tabOrder by mainViewModel.tabOrder.collectAsStateWithLifecycle()
    var selectedTabId by rememberSaveable {
        mutableStateOf(mainViewModel.startupTabId())
    }
    val selectedTab = NavigationRules.resolveSelectedTab(
        selectedId = selectedTabId,
        orderedIds = tabOrder,
        availableIds = MainTabIds.availableNow,
    )
    var settingsPage by rememberSaveable { mutableStateOf(FuyuSettingsPageIds.HOME) }
    val stateHolder = rememberSaveableStateHolder()

    BackHandler(
        enabled = selectedTab == MainTabIds.SETTINGS && settingsPage != FuyuSettingsPageIds.HOME,
    ) {
        settingsPage = FuyuSettingsPageIds.HOME
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabOrder.filter { it in MainTabIds.availableNow }.forEach { tabId ->
                    val (icon, label) = when (tabId) {
                        MainTabIds.LIBRARY -> Icons.Default.LibraryBooks to R.string.library_title
                        else -> Icons.Default.Settings to R.string.settings_title
                    }
                    NavigationBarItem(
                        selected = selectedTab == tabId,
                        onClick = { selectedTabId = tabId },
                        icon = { Icon(icon, contentDescription = stringResource(label)) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        },
    ) { insets ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets),
        ) {
            stateHolder.SaveableStateProvider(selectedTab) {
                when (selectedTab) {
                    MainTabIds.LIBRARY -> LibraryScreen(viewModel = libraryViewModel)
                    MainTabIds.SETTINGS -> SettingsScreen(
                        pageId = settingsPage,
                        settingsViewModel = settingsViewModel,
                        onOpenPage = { settingsPage = it },
                        onBack = { settingsPage = FuyuSettingsPageIds.HOME },
                    )
                }
            }
        }
    }
}

internal object FuyuSettingsPageIds {
    const val HOME = "home"
    const val APPEARANCE = "appearance"
    const val NAVIGATION = "navigation"
    const val ABOUT = "about"
}
