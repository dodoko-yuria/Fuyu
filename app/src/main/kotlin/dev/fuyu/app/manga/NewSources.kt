// SPDX-License-Identifier: GPL-3.0-only
// Source catalog comparison adapted from Kotatsu-Redo MangaSourcesRepository.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

internal fun addedSources(previous: Set<String>?, current: Set<String>): Set<String> =
    if (previous == null) emptySet() else current - previous

internal class NewSources(context: Context, sources: List<ParserMangaSource>) {
    private val prefs = context.roomPreferences("fuyu_new_sources")
    private val known = sources.mapTo(hashSetOf()) { it.name }
    private val _enabled = MutableStateFlow(prefs.getBoolean("suggest", true))
    val enabled = _enabled.asStateFlow()
    private val _pending = MutableStateFlow(emptySet<String>())
    val pending = _pending.asStateFlow()
    init {
        val previous = if (prefs.contains("known")) prefs.getStringSet("known", emptySet()).orEmpty().toSet() else null
        val pending = prefs.getStringSet("pending", emptySet()).orEmpty().toSet().intersect(known) +
            addedSources(previous, known)
        _pending.value = if (_enabled.value) pending else emptySet()
        check(prefs.edit().putStringSet("known", known).putStringSet("pending", _pending.value).commit())
    }
    @Synchronized fun setEnabled(value: Boolean) {
        _enabled.value = value
        if (!value) _pending.value = emptySet()
        check(prefs.edit().putBoolean("suggest", value).putStringSet("pending", _pending.value).commit())
    }
    @Synchronized fun dismiss(names: Set<String>) {
        _pending.value = _pending.value - names
        check(prefs.edit().putStringSet("pending", _pending.value).commit())
    }
}
