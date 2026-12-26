package dev.sakura.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Какие языки источников скрыты в списке «Доступные». Установленные источники видны всегда. */
class SourcePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("sakura_sources", Context.MODE_PRIVATE)

    private val _hidden = MutableStateFlow(prefs.getStringSet("hiddenLangs", emptySet()).orEmpty().toSet())
    val hiddenLangs: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val _pinned = MutableStateFlow(prefs.getStringSet("pinnedSources", emptySet()).orEmpty().toSet())
    val pinned = _pinned.asStateFlow()
    @Synchronized fun togglePin(id: String) {
        val next = if (id in _pinned.value) _pinned.value - id else _pinned.value + id
        prefs.edit().putStringSet("pinnedSources", next).apply()
        _pinned.value = next
    }

    fun setHidden(lang: String, hidden: Boolean) {
        val next = if (hidden) _hidden.value + lang else _hidden.value - lang
        _hidden.value = next
        prefs.edit().putStringSet("hiddenLangs", next).apply()
    }
}
