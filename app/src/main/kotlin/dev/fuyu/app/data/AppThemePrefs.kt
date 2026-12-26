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

    private val _schedule = MutableStateFlow(prefs.getBoolean("themeSchedule", false))
    val schedule = _schedule.asStateFlow()
    private val _dayHour = MutableStateFlow(prefs.getInt("themeDayHour", 7).coerceIn(0, 23))
    val dayHour = _dayHour.asStateFlow()
    private val _nightHour = MutableStateFlow(prefs.getInt("themeNightHour", 20).coerceIn(0, 23))
    val nightHour = _nightHour.asStateFlow()
    fun setSchedule(v: Boolean) { _schedule.value = v; prefs.edit().putBoolean("themeSchedule", v).apply() }
    fun setDayHour(v: Int) { _dayHour.value = v.coerceIn(0, 23); prefs.edit().putInt("themeDayHour", _dayHour.value).apply() }
    fun setNightHour(v: Int) { _nightHour.value = v.coerceIn(0, 23); prefs.edit().putInt("themeNightHour", _nightHour.value).apply() }

    fun setMode(v: String) { _mode.value = v; prefs.edit().putString("mode", v).apply() }

    fun setMaterialYou(v: Boolean) { _materialYou.value = v; prefs.edit().putBoolean("materialYou", v).apply() }

    fun setAccent(c: Int) { _accent.value = c; prefs.edit().putInt("accent", c).apply() }
}
