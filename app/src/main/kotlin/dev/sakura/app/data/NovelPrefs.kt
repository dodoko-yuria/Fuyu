package dev.sakura.app.data

import android.content.Context
import kotlinx.coroutines.flow.asStateFlow

/** Выбор пользователя по конкретному роману: какой перевод (переводчик) показывать. */
class NovelPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("sakura_novel_prefs", Context.MODE_PRIVATE)

    private fun savedSelections() = prefs.all.filterKeys { it.startsWith("tr:") }.mapNotNull { (key, value) ->
        (value as? String)?.let { key.removePrefix("tr:") to it }
    }.toMap()
    private var listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    val selections: kotlinx.coroutines.flow.StateFlow<Map<String, String>> by lazy {
        val state = kotlinx.coroutines.flow.MutableStateFlow(savedSelections())
        listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> state.value = savedSelections() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state.asStateFlow()
    }

    fun translator(pluginId: String, path: String): String? = prefs.getString("tr:" + libraryKey(pluginId, path), null)

    internal fun forgetNovel(pluginId: String, path: String) { prefs.edit().remove("tr:" + libraryKey(pluginId, path)).apply() }

    fun setTranslator(pluginId: String, path: String, name: String) {
        prefs.edit().putString("tr:" + libraryKey(pluginId, path), name).apply()
    }
}
