// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.CrashReportRow
import dev.fuyu.app.data.DiagnosticLogRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val prefs = context.roomPreferences("fuyu_diagnostics")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).diagnosticLogs()
    private val legacyFilePath = File(context.filesDir, "diagnostics/logs.json")
    private val legacyFile = AtomicFile(legacyFilePath)
    private val writer = Executors.newSingleThreadExecutor()
    private var generation = 0L
    private fun decode(raw: String): Pair<List<DiagnosticEntry>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<DiagnosticEntry>() to false
        var complete = true
        val entries = (0 until array.length()).mapNotNull { index ->
            runCatching { DiagnosticEntry.from(array.getJSONObject(index)) }.getOrElse {
                complete = false
                null
            }
        }
        return entries to complete
    }

    private fun readLegacyFile(): Pair<List<DiagnosticEntry>, Boolean> {
        if (!legacyFilePath.exists()) return emptyList<DiagnosticEntry>() to true
        return runCatching {
            legacyFile.openRead().bufferedReader().use { decode(it.readText()) }
        }.getOrElse { emptyList<DiagnosticEntry>() to false }
    }

    private fun DiagnosticEntry.toRow(index: Int) = DiagnosticLogRow(
        scope = scope,
        sortOrder = index,
        time = time,
        network = network,
        message = sanitizeDiagnostic(message).take(8192),
        level = level?.name,
        subsystem = sanitizeDiagnostic(subsystem).take(80),
    )

    private fun DiagnosticLogRow.toEntry() = DiagnosticEntry(
        time = time,
        network = network,
        message = sanitizeDiagnostic(message).take(8192),
        level = DiagnosticLevel.entries.find { it.name == level },
        subsystem = sanitizeDiagnostic(subsystem).take(80),
    )

    private fun bounded(entries: List<DiagnosticEntry>): List<DiagnosticEntry> {
        var bytes = 2
        val accepted = mutableListOf<DiagnosticEntry>()
        for (entry in entries.take(1000)) {
            val length = entry.json().toString().toByteArray(Charsets.UTF_8).size +
                if (accepted.isEmpty()) 0 else 1
            if (bytes + length > 1024 * 1024) break
            bytes += length
            accepted += entry
        }
        return accepted
    }

    private fun readPersistent(): List<DiagnosticEntry> {
        if (!migrations.getBoolean("diagnostics_relational_v1", false)) {
            val (diskEntries, diskComplete) = readLegacyFile()
            val legacyRaw = prefs.getString("entries", "[]") ?: "[]"
            val (preferenceEntries, preferencesComplete) = decode(legacyRaw)
            val visibleLegacy = preferenceEntries.filterNot {
                prefs.getBoolean(if (it.network) "hideLegacyNetwork" else "hideLegacyApp", false)
            }
            val imported = bounded((diskEntries + visibleLegacy).distinct().sortedByDescending { it.time })
            check(AppPreferences.commitDatabaseWrite {
                dao.replace(scope, imported.mapIndexed { index, entry -> entry.toRow(index) })
            }) { "Could not migrate diagnostic logs to Room" }
            check(migrations.edit().putBoolean("diagnostics_relational_v1", true).commit()) {
                "Could not mark diagnostic-log migration complete"
            }
            if (preferencesComplete) {
                prefs.edit().remove("entries").remove("hideLegacyApp").remove("hideLegacyNetwork").commit()
            }
            if (diskComplete) runCatching { legacyFile.delete() }
        }
        check(AppPreferences.awaitWrites()) { "Could not wait for diagnostic-log writes" }
        return runBlocking(Dispatchers.IO) { dao.all(scope).map { it.toEntry() } }
    }

    private var disk = readPersistent()
    private val _entries = kotlinx.coroutines.flow.MutableStateFlow(disk)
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
                if (_fileEnabled.value && epoch == generation) {
                    val accepted = bounded(entries)
                    if (AppPreferences.commitDatabaseWrite {
                            dao.replace(scope, accepted.mapIndexed { index, entry -> entry.toRow(index) })
                        }
                    ) {
                        disk = accepted
                    }
                }
            }
        }
    }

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
        if (disk.isNotEmpty()) {
            val accepted = bounded(remaining)
            if (AppPreferences.commitDatabaseWrite {
                    dao.replace(scope, accepted.mapIndexed { index, entry -> entry.toRow(index) })
                }
            ) {
                disk = accepted
            }
        }
        if (_fileEnabled.value) enqueue(_entries.value)
    }
}

/** Crashes are independent of optional event logging and are capped at five. */
internal object CrashJournal {
    private fun prefs(context: Context) = context.roomPreferences("fuyu_crash")

    private fun parse(raw: String): Pair<List<String>, Boolean> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList<String>() to false
        var complete = true
        val reports = (0 until array.length()).mapNotNull { index ->
            runCatching { sanitizeDiagnostic(array.getString(index)).take(16000) }.getOrElse {
                complete = false
                null
            }
        }
        return reports to complete
    }

    private fun migrate(context: Context) {
        val p = prefs(context)
        val migrations = context.roomPreferences("__fuyu_migrations")
        val scope = AppPreferences.preferenceScope(context)
        if (migrations.getBoolean("crash_reports_relational_v1", false)) return
        val raw = p.getString("reports", "[]") ?: "[]"
        val (reports, complete) = parse(raw)
        val legacy = runCatching { p.getString("last", null) }.getOrNull()
            ?.let { sanitizeDiagnostic(it).take(16000) }
        val imported = (reports + listOfNotNull(legacy?.takeUnless { it in reports })).take(5)
        val dao = AppPreferences.database(context.applicationContext).crashReports()
        check(AppPreferences.commitDatabaseWrite {
            dao.replace(scope, imported.mapIndexed { index, report -> CrashReportRow(scope, index, report) })
        }) { "Could not migrate crash reports to Room" }
        check(migrations.edit().putBoolean("crash_reports_relational_v1", true).commit()) {
            "Could not mark crash-report migration complete"
        }
        if (complete) p.edit().remove("reports").remove("last").commit()
    }

    private fun write(context: Context, reports: List<String>) {
        val scope = AppPreferences.preferenceScope(context)
        val dao = AppPreferences.database(context.applicationContext).crashReports()
        val rows = reports.take(5).mapIndexed { index, report ->
            CrashReportRow(scope, index, sanitizeDiagnostic(report).take(16000))
        }
        check(AppPreferences.commitDatabaseWrite { dao.replace(scope, rows) }) { "Could not save crash reports" }
    }

    @Synchronized
    fun read(context: Context): List<String> {
        migrate(context)
        val scope = AppPreferences.preferenceScope(context)
        val dao = AppPreferences.database(context.applicationContext).crashReports()
        check(AppPreferences.awaitWrites()) { "Could not wait for crash-report writes" }
        return runBlocking(Dispatchers.IO) { dao.all(scope).map { it.report } }
    }

    @Synchronized
    fun append(context: Context, error: Throwable) {
        val report = java.text.DateFormat.getDateTimeInstance().format(java.util.Date()) + "\n" + diagnosticCause(error)
        write(context, (listOf(report) + read(context)).take(5))
    }

    @Synchronized
    fun clear(context: Context) {
        migrate(context)
        write(context, emptyList())
    }
}
