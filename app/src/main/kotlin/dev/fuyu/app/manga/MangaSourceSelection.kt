// SPDX-License-Identifier: GPL-3.0-only
// Source selection and local-only availability ranking adapted from Kotatsu-Redo
// SourceRanker and SourceProbeRecorder. No scores are uploaded.
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal class SourceDisabled(val sourceName: String) : IOException("Source disabled")

internal enum class SourceHealth { AVAILABLE, OFFLINE, LOGIN, TEMPORARY_ERROR, NO_DATA }

internal data class SourceObservation(val result: SourceHealth, val successes: Int, val failures: Int, val time: Long)

internal fun sourceFailure(error: Throwable, online: Boolean): SourceHealth {
    if (!online) return SourceHealth.OFFLINE
    val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(8).toList()
    return when {
        causes.any { it is AuthRequiredException } -> SourceHealth.LOGIN
        causes.any { it is HttpStatusException && it.statusCode in setOf(401, 403) } -> SourceHealth.LOGIN
        causes.any { it is MangaBrowserActionRequired } -> SourceHealth.LOGIN
        else -> SourceHealth.TEMPORARY_ERROR
    }
}

internal fun canTryMirror(error: Throwable): Boolean {
    val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(8).toList()
    if (causes.any { it is AuthRequiredException || it is MangaBrowserActionRequired ||
            it is HttpStatusException && it.statusCode in setOf(401, 403, 407, 429) }) return false
    return causes.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException ||
        it is SocketTimeoutException || it is HttpStatusException && it.statusCode in 502..504 }
}

internal class MangaSourceSelection(context: Context, sources: List<ParserMangaSource>) {
    private val prefs = context.getSharedPreferences("fuyu_sources", Context.MODE_PRIVATE)
    private val search = context.getSharedPreferences("fuyu_search", Context.MODE_PRIVATE)
    private val known = sources.mapTo(hashSetOf()) { it.name }
    private val pinned = prefs.getStringSet("pinned", emptySet()).orEmpty().toSet().intersect(known)
    private val legacySearch = search.getStringSet("sources", null)?.toSet()?.intersect(known)
    private val initial = legacySearch ?: pinned.ifEmpty {
        sources.filter { it.locale.substringBefore('-').equals("en", true) }.take(3).mapTo(hashSetOf()) { it.name }
    }
    private val _enabled = MutableStateFlow(if (prefs.contains("enabled"))
        prefs.getStringSet("enabled", emptySet()).orEmpty().toSet().intersect(known) else initial)
    val enabled = _enabled.asStateFlow()
    private val _pending = MutableStateFlow(if (prefs.contains("enabled")) emptySet() else pinned - initial)
    val pending = _pending.asStateFlow()
    private val _rank = MutableStateFlow(prefs.getBoolean("rankLocally", false))
    val rankLocally = _rank.asStateFlow()
    private val healthPrefs = context.getSharedPreferences("fuyu_source_health", Context.MODE_PRIVATE)
    private fun readHealth(): Map<String, SourceObservation> = healthPrefs.all.mapNotNull { (name, value) ->
        runCatching {
            val obj = JSONObject(value as String)
            name to SourceObservation(SourceHealth.valueOf(obj.getString("result")), obj.optInt("ok"),
                obj.optInt("fail"), obj.optLong("time"))
        }.getOrNull()
    }.toMap()
    private val _health = MutableStateFlow(readHealth())
    val health = _health.asStateFlow()

    init {
        if (!prefs.contains("enabled")) prefs.edit().putStringSet("enabled", initial)
            .putStringSet("pendingPinned", pinned - initial).remove("pinned").apply()
        else _pending.value = prefs.getStringSet("pendingPinned", emptySet()).orEmpty().toSet().intersect(known) - _enabled.value
    }
    @Synchronized fun setEnabled(name: String, enabled: Boolean) {
        if (name !in known) return
        val next = if (enabled) _enabled.value + name else _enabled.value - name
        _enabled.value = next
        _pending.value = _pending.value - name
        prefs.edit().putStringSet("enabled", next).putStringSet("pendingPinned", _pending.value).apply()
    }
    @Synchronized fun resolvePinned(include: Boolean) {
        if (include) _enabled.value = _enabled.value + _pending.value
        _pending.value = emptySet()
        prefs.edit().putStringSet("enabled", _enabled.value).remove("pendingPinned").apply()
    }
    fun setRankLocally(value: Boolean) { _rank.value = value; prefs.edit().putBoolean("rankLocally", value).apply() }
    fun isEnabled(source: ParserMangaSource) = source.name in _enabled.value
    fun searchNames(): Set<String> = search.getStringSet("sources", null)?.toSet()?.intersect(_enabled.value) ?: _enabled.value

    @Synchronized fun record(name: String, result: SourceHealth) {
        val old = _health.value[name]
        val ok = ((old?.successes ?: 0) + if (result == SourceHealth.AVAILABLE) 1 else 0).coerceAtMost(1000)
        val fail = ((old?.failures ?: 0) + if (result == SourceHealth.TEMPORARY_ERROR) 1 else 0).coerceAtMost(1000)
        val value = SourceObservation(result, ok, fail, System.currentTimeMillis())
        _health.value = _health.value + (name to value)
        healthPrefs.edit().putString(name, JSONObject().put("result", result.name).put("ok", ok)
            .put("fail", fail).put("time", value.time).toString()).apply()
    }
}

/** Unknown sources retain a neutral prior and remain visible. Offline and login do not lower rank. */
internal fun localSourceScore(value: SourceObservation?): Double {
    if (value == null) return .5
    val score = (value.successes + 1.0) / (value.successes + value.failures + 2.0)
    val age = (System.currentTimeMillis() - value.time).coerceAtLeast(0)
    val weight = if (age > 30L * 24 * 60 * 60 * 1000) .5 else 1.0
    return .5 + (score - .5) * weight
}
