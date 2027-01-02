// SPDX-License-Identifier: GPL-3.0-only
// Domain validation follows Kotatsu-Redo SourceSettings, with separate user and automatic choices.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.net.IDN

/** A site address is stored as a canonical HTTPS host, without credentials or URL parameters. */
internal fun normalizeSourceDomain(input: String): String? {
    val raw = input.trim()
    if (raw.isEmpty() || raw.length > 512 || raw.any { it.isISOControl() || it.isWhitespace() }) return null
    val url = (if ("://" in raw) raw else "https://$raw").toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443 ||
        url.query != null || url.fragment != null) return null
    val host = runCatching { IDN.toASCII(url.host).lowercase().trimEnd('.') }.getOrNull() ?: return null
    val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    return host.takeIf { it.length <= 253 && it.contains('.') && it.split('.').all(label::matches) }
}

internal class MangaSourcePreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_parser_preferences")
    private fun name(source: MangaSource, key: ConfigKey<*>) = source.name + ":" + key.key
    private fun automatic(source: MangaSource) = "auto:" + source.name
    private fun history(source: MangaSource) = "domains:" + source.name
    fun previousDomains(source: MangaSource): Set<String> = prefs.getStringSet(history(source), emptySet()).orEmpty().toSet()
    fun hasExplicitDomain(source: MangaSource, key: ConfigKey.Domain) = prefs.contains(name(source, key))
    fun setAutomaticDomain(source: MangaSource, domain: String) {
        normalizeSourceDomain(domain)?.let { prefs.edit().putString(automatic(source), it).apply() }
    }
    fun clearAutomaticDomain(source: MangaSource) { prefs.edit().remove(automatic(source)).apply() }
    fun signature(source: MangaSource): String = prefs.all.entries
        .filter { it.key.startsWith(source.name + ":") || it.key == automatic(source) }.sortedBy { it.key }
        .joinToString("\u0000") { "${it.key.length}:${it.key}:${it.value}" }

    fun config(source: MangaSource): MangaSourceConfig = object : MangaSourceConfig {
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: ConfigKey<T>): T {
            val default = key.defaultValue
            return try {
                when (default) {
                    is Boolean -> prefs.getBoolean(name(source, key), default)
                    is String -> if (key is ConfigKey.Domain)
                        prefs.getString(name(source, key), null) ?: prefs.getString(automatic(source), default) ?: default
                    else prefs.getString(name(source, key), default) ?: default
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
            when (key.defaultValue) {
                is Boolean -> if (value is Boolean) edit.putBoolean(name(source, key), value)
                is String -> if (value is String) {
                    val clean = value.trim().take(512)
                    val valid = when (key) {
                        is ConfigKey.Domain -> normalizeSourceDomain(clean)
                        is ConfigKey.PreferredImageServer -> clean.takeIf { it in key.presetValues.values }
                        else -> clean.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
                    }
                    if (valid != null) {
                        edit.putString(name(source, key), valid)
                        if (key is ConfigKey.Domain) {
                            val old = value(source, key) as? String
                            val hosts = (previousDomains(source) + listOfNotNull(old, valid)).mapNotNull(::normalizeSourceDomain)
                            edit.putStringSet(history(source), hosts.takeLast(16).toSet()).remove(automatic(source))
                        }
                    }
                }
            }
        }
        edit.apply()
    }

    fun reset(source: MangaSource, keys: List<ConfigKey<*>>) {
        val edit = prefs.edit()
        keys.forEach { edit.remove(name(source, it)) }
        if (keys.any { it is ConfigKey.Domain }) edit.remove(automatic(source))
        edit.apply()
    }
}
