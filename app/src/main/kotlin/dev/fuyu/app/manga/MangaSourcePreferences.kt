// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.model.MangaSource

/** Values are scoped to a parser source. Only keys declared by that parser are offered in the UI. */
internal class MangaSourcePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_parser_preferences", Context.MODE_PRIVATE)
    private fun name(source: MangaSource, key: ConfigKey<*>) = source.name + ":" + key.key

    // Used only as input to a session hash. Values are never written to the details cache.
    fun signature(source: MangaSource): String = prefs.all.entries
        .filter { it.key.startsWith(source.name + ":") }.sortedBy { it.key }
        .joinToString("\u0000") { "${it.key.length}:${it.key}:${it.value}" }

    fun config(source: MangaSource): MangaSourceConfig = object : MangaSourceConfig {
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: ConfigKey<T>): T {
            val name = name(source, key)
            val default = key.defaultValue
            return try {
                when (default) {
                    is Boolean -> prefs.getBoolean(name, default)
                    is String -> prefs.getString(name, default) ?: default
                    else -> default
                } as T
            } catch (_: ClassCastException) { default }
        }
    }

    fun value(source: MangaSource, key: ConfigKey<*>): Any? = config(source).get(key)

    fun save(source: MangaSource, keys: List<ConfigKey<*>>, values: Map<String, Any>) {
        val edit = prefs.edit()
        keys.forEach { key ->
            val value = values[key.key] ?: return@forEach
            when (val default = key.defaultValue) {
                is Boolean -> if (value is Boolean) edit.putBoolean(name(source, key), value)
                is String -> if (value is String) {
                    val clean = value.trim().take(512)
                    val valid = when (key) {
                        is ConfigKey.Domain -> clean in key.presetValues
                        is ConfigKey.PreferredImageServer -> clean in key.presetValues.values
                        else -> clean.isNotBlank() && clean.none { it.isISOControl() }
                    }
                    if (valid) edit.putString(name(source, key), clean)
                }
                else -> Unit
            }
        }
        edit.apply()
    }

    fun reset(source: MangaSource, keys: List<ConfigKey<*>>) {
        val edit = prefs.edit()
        keys.forEach { edit.remove(name(source, it)) }
        edit.apply()
    }
}
