package dev.fuyu.app.ui.model

import androidx.lifecycle.ViewModel
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.domain.navigation.MainTabIds
import dev.fuyu.app.domain.navigation.NavigationRules
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(private val preferences: AppThemePrefs) : ViewModel() {
    val tabOrder: StateFlow<List<String>> = preferences.tabOrder

    fun startupTabId(): String =
        NavigationRules.resolveStartupTab(preferences.startupTab.value, MainTabIds.availableNow)

    fun moveTab(tabId: String, delta: Int) = preferences.moveTab(tabId, delta)
}
