package dev.fuyu.app.data

import android.content.Context
import dev.fuyu.app.domain.navigation.LibraryLayout
import dev.fuyu.app.domain.navigation.MainTabIds
import dev.fuyu.app.domain.navigation.NavigationRules
import dev.fuyu.app.domain.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val DEFAULT_ACCENT: Int = 0xFF2196F3.toInt()

class AppThemePrefs(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "fuyu_preferences",
        Context.MODE_PRIVATE,
    )

    private val _themeMode = MutableStateFlow(ThemeMode.fromId(preferences.getString("theme_mode", null)))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _accent = MutableStateFlow(preferences.getInt("accent", DEFAULT_ACCENT))
    val accent: StateFlow<Int> = _accent.asStateFlow()

    private val _materialYou = MutableStateFlow(preferences.getBoolean("material_you", true))
    val materialYou: StateFlow<Boolean> = _materialYou.asStateFlow()

    private val _tabOrder = MutableStateFlow(
        NavigationRules.normalizeTabOrder(preferences.getString("tab_order", null)?.split(',')),
    )
    val tabOrder: StateFlow<List<String>> = _tabOrder.asStateFlow()

    private val _startupTab = MutableStateFlow(
        NavigationRules.resolveStartupTab(
            preferences.getString("startup_tab", MainTabIds.LIBRARY),
            MainTabIds.availableNow,
        ),
    )
    val startupTab: StateFlow<String> = _startupTab.asStateFlow()

    private val _libraryLayout = MutableStateFlow(
        LibraryLayout.fromId(preferences.getString("library_layout", LibraryLayout.GRID.id)),
    )
    val libraryLayout: StateFlow<LibraryLayout> = _libraryLayout.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        preferences.edit().putString("theme_mode", mode.id).apply()
    }

    fun setAccent(color: Int) {
        _accent.value = color
        preferences.edit().putInt("accent", color).apply()
    }

    fun setMaterialYou(enabled: Boolean) {
        _materialYou.value = enabled
        preferences.edit().putBoolean("material_you", enabled).apply()
    }

    fun moveTab(tabId: String, delta: Int) {
        val next = NavigationRules.moveTab(_tabOrder.value, tabId, delta)
        if (next == _tabOrder.value) return
        _tabOrder.value = next
        preferences.edit().putString("tab_order", next.joinToString(",")).apply()
    }

    fun setStartupTab(tabId: String) {
        if (tabId !in MainTabIds.availableNow) return
        _startupTab.value = tabId
        preferences.edit().putString("startup_tab", tabId).apply()
    }

    fun setLibraryLayout(layout: LibraryLayout) {
        _libraryLayout.value = layout
        preferences.edit().putString("library_layout", layout.id).apply()
    }
}
