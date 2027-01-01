package dev.fuyu.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val THEME_SYSTEM = "system"
const val THEME_LIGHT = "light"
const val THEME_DARK = "dark"
const val THEME_AMOLED = "amoled"

/** Цвет акцента по умолчанию, когда Material You выключен: голубой. */
const val DEFAULT_ACCENT: Int = 0xFF2196F3.toInt()

/** Оформление всего приложения (не читалки): тема, Material You и свой акцентный цвет. */
class AppThemePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_theme", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(prefs.getString("mode", THEME_SYSTEM) ?: THEME_SYSTEM)
    /** THEME_SYSTEM, THEME_LIGHT, THEME_DARK или THEME_AMOLED (тёмная с чёрным фоном). */
    val mode: StateFlow<String> = _mode.asStateFlow()

    private val _materialYou = MutableStateFlow(prefs.getBoolean("materialYou", true))
    val materialYou: StateFlow<Boolean> = _materialYou.asStateFlow()

    private val _accent = MutableStateFlow(prefs.getInt("accent", DEFAULT_ACCENT))
    val accent: StateFlow<Int> = _accent.asStateFlow()

    private val _palette = MutableStateFlow(ThemePalette.restore(prefs.getString("palette", null), _materialYou.value, _accent.value, android.os.Build.VERSION.SDK_INT, prefs.getInt("paletteVersion", 0) < 2))
    val palette: StateFlow<ThemePalette> = _palette.asStateFlow()

    init {
        // Persist the resolved ID once, including after an unknown ID from a newer version.
        _materialYou.value = _palette.value == ThemePalette.DYNAMIC
        prefs.edit().putString("palette", _palette.value.id)
            .putBoolean("materialYou", _materialYou.value).putInt("paletteVersion", 2).apply()
    }

    private val _schedule = MutableStateFlow(prefs.getBoolean("themeSchedule", false))
    val schedule = _schedule.asStateFlow()
    private val _dayHour = MutableStateFlow(prefs.getInt("themeDayHour", 7).coerceIn(0, 23))
    val dayHour = _dayHour.asStateFlow()
    private val _nightHour = MutableStateFlow(prefs.getInt("themeNightHour", 20).coerceIn(0, 23))
    val nightHour = _nightHour.asStateFlow()
    fun setSchedule(v: Boolean) { _schedule.value = v; prefs.edit().putBoolean("themeSchedule", v).apply() }
    fun setDayHour(v: Int) { _dayHour.value = v.coerceIn(0, 23); prefs.edit().putInt("themeDayHour", _dayHour.value).apply() }
    fun setNightHour(v: Int) { _nightHour.value = v.coerceIn(0, 23); prefs.edit().putInt("themeNightHour", _nightHour.value).apply() }

    private val defaultTabs = listOf("history", "library", "feed", "plugins", "settings")
    private val _tabs = MutableStateFlow(prefs.getString("tabOrder", null)?.split(',')?.let { saved ->
        when {
            saved.size == defaultTabs.size && saved.toSet() == defaultTabs.toSet() -> saved
            saved.size == 4 && saved.toSet() == defaultTabs.filterNot { it == "feed" }.toSet() ->
                saved.toMutableList().apply { add(indexOf("library") + 1, "feed") }.toList()
            else -> defaultTabs
        }
    } ?: defaultTabs)
    val tabs = _tabs.asStateFlow()
    fun moveTab(from: Int, to: Int) {
        if (from !in _tabs.value.indices || to !in _tabs.value.indices || from == to) return
        val order = _tabs.value.toMutableList().apply { add(to, removeAt(from)) }.toList()
        _tabs.value = order
        prefs.edit().putString("tabOrder", order.joinToString(",")).apply()
    }

    fun setMode(v: String) { _mode.value = v; prefs.edit().putString("mode", v).apply() }

    fun setPalette(palette: ThemePalette) {
        _palette.value = palette
        val dynamic = palette == ThemePalette.DYNAMIC
        _materialYou.value = dynamic
        prefs.edit().putString("palette", palette.id).putBoolean("materialYou", dynamic).apply()
    }

    /** Kept for callers that still select the previous Material You preference. */
    fun setMaterialYou(enabled: Boolean) {
        setPalette(if (enabled) ThemePalette.DYNAMIC else ThemePalette.CUSTOM)
    }

    fun setAccent(c: Int) {
        _accent.value = c
        _palette.value = ThemePalette.CUSTOM
        _materialYou.value = false
        prefs.edit().putInt("accent", c).putString("palette", ThemePalette.CUSTOM.id)
            .putBoolean("materialYou", false).apply()
    }
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _mode.value = prefs.getString("mode", THEME_SYSTEM) ?: THEME_SYSTEM
        _accent.value = prefs.getInt("accent", DEFAULT_ACCENT)
        _palette.value = ThemePalette.restore(prefs.getString("palette", null),
            prefs.getBoolean("materialYou", true), _accent.value, android.os.Build.VERSION.SDK_INT,
            prefs.getInt("paletteVersion", 0) < 2)
        _materialYou.value = _palette.value == ThemePalette.DYNAMIC
        _schedule.value = prefs.getBoolean("themeSchedule", false)
        _dayHour.value = prefs.getInt("themeDayHour", 7).coerceIn(0, 23)
        _nightHour.value = prefs.getInt("themeNightHour", 20).coerceIn(0, 23)
        val saved = prefs.getString("tabOrder", null)?.split(',')
        if (saved != null && saved.size == defaultTabs.size && saved.toSet() == defaultTabs.toSet()) _tabs.value = saved
    }
    init { prefs.registerOnSharedPreferenceChangeListener(listener) }

}
