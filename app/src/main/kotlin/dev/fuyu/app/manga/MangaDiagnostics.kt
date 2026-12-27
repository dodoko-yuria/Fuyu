// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Remove credentials and query strings before a log is shared. */
internal fun sanitizeDiagnostic(text: String): String = text
    .replace(Regex("(?i)(authorization|cookie|set-cookie|password|token|api[_-]?key)\\s*[:=]\\s*[^\\r\\n]+"), "$1=[redacted]")
    .replace(Regex("(https?://[^\\s?#]+)\\?[^\\s#]*", RegexOption.IGNORE_CASE), "$1?[redacted]")

internal data class DiagnosticEntry(val time: Long, val network: Boolean, val message: String)

internal class MangaDiagnostics(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_diagnostics", Context.MODE_PRIVATE)
    private fun load(): List<DiagnosticEntry> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            DiagnosticEntry(item.getLong("time"), item.getBoolean("network"), item.getString("message"))
        }
    }.getOrDefault(emptyList())
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled = _enabled.asStateFlow()
    private val _verbose = MutableStateFlow(prefs.getBoolean("verbose", false))
    val verbose = _verbose.asStateFlow()

    fun setEnabled(value: Boolean) { _enabled.value = value; prefs.edit().putBoolean("enabled", value).apply() }
    fun setVerbose(value: Boolean) { _verbose.value = value; prefs.edit().putBoolean("verbose", value).apply() }

    @Synchronized fun record(message: String, network: Boolean = false, debug: Boolean = false) {
        if (!_enabled.value || debug && !_verbose.value) return
        val entries = (listOf(DiagnosticEntry(System.currentTimeMillis(), network, sanitizeDiagnostic(message).take(500))) + _entries.value).take(200)
        val json = JSONArray().apply {
            entries.forEach { put(JSONObject().put("time", it.time).put("network", it.network).put("message", it.message)) }
        }
        prefs.edit().putString("entries", json.toString()).apply()
        _entries.value = entries
    }

    @Synchronized fun clear(network: Boolean) {
        val remaining = _entries.value.filter { it.network != network }
        val json = JSONArray().apply {
            remaining.forEach { put(JSONObject().put("time", it.time).put("network", it.network).put("message", it.message)) }
        }
        prefs.edit().putString("entries", json.toString()).apply()
        _entries.value = remaining
    }
}
