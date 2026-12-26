package dev.fuyu.app.ui.model

import androidx.lifecycle.ViewModel
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.domain.theme.ThemeMode
import kotlinx.coroutines.flow.StateFlow

class SettingsViewModel(private val preferences: AppThemePrefs) : ViewModel() {
    val themeMode: StateFlow<ThemeMode> = preferences.themeMode
    val accent: StateFlow<Int> = preferences.accent
    val materialYou: StateFlow<Boolean> = preferences.materialYou
    val tabOrder: StateFlow<List<String>> = preferences.tabOrder
    val startupTab: StateFlow<String> = preferences.startupTab

    fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    fun setAccent(color: Int) = preferences.setAccent(color)
    fun setMaterialYou(enabled: Boolean) = preferences.setMaterialYou(enabled)
    fun moveTab(tabId: String, delta: Int) = preferences.moveTab(tabId, delta)
    fun setStartupTab(tabId: String) = preferences.setStartupTab(tabId)
}
