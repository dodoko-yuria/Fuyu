// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Apply to messages, legacy records and crashes before they leave the process. */
internal fun sanitizeDiagnostic(text: String): String = text
    .replace(Regex("""(?i)(https?://)[^/@\s]+@"""), "$1[redacted]@")
    .replace(Regex("""(?i)(https?://[^\s?#]+)[?#][^\s]*"""), "$1?[redacted]")
    .replace(Regex("""(?im)(authorization|set-cookie|cookie|password|token|api[_-]?key|username|account|email)\s*[:=]\s*[^\r\n]+"""), "$1=[redacted]")
    .replace(Regex("""(?i)"(authorization|cookie|password|token|api[_-]?key|username|account|email)"\s*:\s*"[^"]*""""), "\"$1\":\"[redacted]\"")
    .replace(Regex("""(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""), "[redacted]")

internal enum class DiagnosticLevel { DEBUG, INFO, WARN, ERROR }

internal data class DiagnosticEntry(
    val time: Long, val network: Boolean, val message: String,
    val level: DiagnosticLevel? = null, val subsystem: String = "",
) {
    fun json() = JSONObject().put("time", time).put("network", network).put("message", sanitizeDiagnostic(message))
        .put("level", level?.name).put("subsystem", sanitizeDiagnostic(subsystem))
    companion object {
        fun from(o: JSONObject) = DiagnosticEntry(o.getLong("time"), o.optBoolean("network"),
            sanitizeDiagnostic(o.getString("message")).take(8192),
            DiagnosticLevel.entries.find { it.name == o.optString("level") },
            sanitizeDiagnostic(o.optString("subsystem")).take(80))
    }
}

internal fun diagnosticCause(error: Throwable): String = sanitizeDiagnostic(buildString {
    var current: Throwable? = error
    repeat(3) {
        val e = current ?: return@repeat
        if (isNotEmpty()) append("\nCaused by: ")
        append(e.javaClass.name).append(": ").append(e.message.orEmpty())
        e.stackTrace.take(8).forEach { append("\n  at ").append(it.toString()) }
        current = e.cause?.takeUnless { it === e }
    }
}).take(8192)

internal class MangaDiagnostics(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_diagnostics", Context.MODE_PRIVATE)
    private val file = AtomicFile(File(context.filesDir, "diagnostics/logs.json"))
    private val writer = Executors.newSingleThreadExecutor()
    private var generation = 0L
    private fun decode(raw: String): List<DiagnosticEntry> = runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i -> runCatching { DiagnosticEntry.from(array.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())

    private var disk = runCatching { file.openRead().bufferedReader().use { decode(it.readText()) } }.getOrDefault(emptyList())
    private val legacy = decode(prefs.getString("entries", "[]") ?: "[]").filterNot {
        prefs.getBoolean(if (it.network) "hideLegacyNetwork" else "hideLegacyApp", false)
    }
    private val _entries = kotlinx.coroutines.flow.MutableStateFlow((disk + legacy).distinct().sortedByDescending { it.time }.take(1000))
    val entries = _entries.asStateFlow()
    private val _enabled = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled = _enabled.asStateFlow()
    private val _verbose = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("verbose", false))
    val verbose = _verbose.asStateFlow()
    private val _fileEnabled = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("fileEnabled", false))
    val fileEnabled = _fileEnabled.asStateFlow()

    @Synchronized fun setEnabled(value: Boolean) { _enabled.value = value; prefs.edit().putBoolean("enabled", value).apply() }
    @Synchronized fun setVerbose(value: Boolean) { _verbose.value = value; prefs.edit().putBoolean("verbose", value).apply() }
    @Synchronized fun setFileEnabled(value: Boolean) {
        generation++
        _fileEnabled.value = value
        prefs.edit().putBoolean("fileEnabled", value).apply()
        if (value) enqueue(_entries.value)
    }

    private fun enqueue(entries: List<DiagnosticEntry>) {
        val epoch = generation
        writer.execute {
            synchronized(this) {
                if (_fileEnabled.value && epoch == generation && runCatching { persist(entries) }.isSuccess) {
                    if (legacy.isNotEmpty()) prefs.edit().remove("entries").remove("hideLegacyApp").remove("hideLegacyNetwork").apply()
                }
            }
        }
    }

    /** Keep the newest complete records within the actual UTF-8 byte limit. */
    private fun persist(entries: List<DiagnosticEntry>) {
        val array = JSONArray()
        var bytes = 2
        val accepted = mutableListOf<DiagnosticEntry>()
        for (entry in entries) {
            val obj = entry.json()
            val length = obj.toString().toByteArray(Charsets.UTF_8).size + if (accepted.isEmpty()) 0 else 1
            if (bytes + length > 1024 * 1024) break
            bytes += length
            array.put(obj)
            accepted.add(entry)
        }
        val parent = File(contextDir)
        check(parent.exists() || parent.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write(array.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
            disk = accepted
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private val contextDir = File(context.filesDir, "diagnostics").absolutePath

    @Synchronized fun record(message: String, network: Boolean = false, debug: Boolean = false,
        level: DiagnosticLevel = if (debug) DiagnosticLevel.DEBUG else DiagnosticLevel.INFO,
        subsystem: String = if (network) "network" else "app", error: Throwable? = null) {
        if (!_enabled.value || level == DiagnosticLevel.DEBUG && !_verbose.value) return
        val clean = sanitizeDiagnostic(message + (error?.let { "\n" + diagnosticCause(it) } ?: "")).take(8192)
        val next = (listOf(DiagnosticEntry(System.currentTimeMillis(), network, clean, level,
            sanitizeDiagnostic(subsystem).take(80))) + _entries.value).take(1000)
        _entries.value = next
        if (_fileEnabled.value) enqueue(next)
    }

    @Synchronized fun clear(network: Boolean) {
        generation++
        _entries.value = _entries.value.filter { it.network != network }
        prefs.edit().putBoolean(if (network) "hideLegacyNetwork" else "hideLegacyApp", true).apply()
        val remaining = disk.filter { it.network != network }
        if (disk.isNotEmpty()) runCatching { persist(remaining) }
        if (_fileEnabled.value) enqueue(_entries.value)
    }
}

/** Crashes are independent of optional event logging and are capped at five. */
internal object CrashJournal {
    private fun prefs(context: Context) = context.getSharedPreferences("fuyu_crash", Context.MODE_PRIVATE)
    fun read(context: Context): List<String> {
        val p = prefs(context)
        val list = runCatching {
            val a = JSONArray(p.getString("reports", "[]"))
            (0 until a.length()).map { sanitizeDiagnostic(a.getString(it)).take(16000) }
        }.getOrDefault(emptyList())
        val legacy = p.getString("last", null)?.let { sanitizeDiagnostic(it).take(16000) }
        return (list + listOfNotNull(legacy?.takeUnless { it in list })).take(5)
    }
    @Synchronized fun append(context: Context, error: Throwable) {
        val report = java.text.DateFormat.getDateTimeInstance().format(java.util.Date()) + "\n" + diagnosticCause(error)
        prefs(context).edit().putString("reports", JSONArray((listOf(report) + read(context)).take(5)).toString())
            .remove("last").commit()
    }
    @Synchronized fun clear(context: Context) { prefs(context).edit().remove("reports").remove("last").commit() }
}
