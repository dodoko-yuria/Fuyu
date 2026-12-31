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
import org.json.JSONArray
import java.util.UUID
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

internal data class SourceProfile(val id: String, val name: String, val languages: Set<String>, val sources: Set<String>) {
    fun json() = JSONObject().put("id", id).put("name", name)
        .put("languages", JSONArray(languages.sorted())).put("sources", JSONArray(sources.sorted()))
    companion object {
        fun from(o: JSONObject): SourceProfile {
            fun strings(key: String): Set<String> {
                val a = o.getJSONArray(key)
                require(a.length() <= 10000)
                return (0 until a.length()).mapTo(linkedSetOf()) { a.getString(it).also { s -> require(s.length <= 200) } }
            }
            return SourceProfile(o.getString("id").also { require(it.length in 1..100) },
                o.getString("name").also { require(it.isNotBlank() && it.length <= 100) }, strings("languages"), strings("sources"))
        }
    }
}

/** Applying or deleting a profile never changes source credentials or per-source settings. */
internal data class SourceProfileSelection(
    val languages: Set<String>, val sources: Set<String>, val profiles: List<SourceProfile>, val active: String?,
) {
    fun apply(id: String): SourceProfileSelection {
        val profile = profiles.find { it.id == id } ?: return this
        return copy(languages = profile.languages, sources = profile.sources, active = id)
    }
    fun delete(id: String) = copy(profiles = profiles.filterNot { it.id == id }, active = active?.takeUnless { it == id })
    fun save(profile: SourceProfile): SourceProfileSelection {
        val next = copy(profiles = profiles.filterNot { it.id == profile.id } + profile)
        return if (active == profile.id) next.apply(profile.id) else next
    }
}

internal class MangaSourceSelection(context: Context, sources: List<ParserMangaSource>) {
    private val prefs = context.getSharedPreferences("fuyu_sources", Context.MODE_PRIVATE)
    private val search = context.getSharedPreferences("fuyu_search", Context.MODE_PRIVATE)
    private val known = sources.mapTo(hashSetOf()) { it.name }
    private val knownLanguages = sources.mapTo(hashSetOf()) { it.locale }
    private val pinned = prefs.getStringSet("pinned", emptySet()).orEmpty().toSet().intersect(known)
    private val legacySearch = search.getStringSet("sources", null)?.toSet()?.intersect(known)
    private val initial = legacySearch ?: pinned.ifEmpty {
        sources.filter { it.locale.substringBefore('-').equals("en", true) }.take(3).mapTo(hashSetOf()) { it.name }
    }
    private val _enabled = MutableStateFlow(if (prefs.contains("enabled"))
        prefs.getStringSet("enabled", emptySet()).orEmpty().toSet() else initial)
    val enabled = _enabled.asStateFlow()
    private val _languages = MutableStateFlow(if (prefs.contains("languages"))
        prefs.getStringSet("languages", emptySet()).orEmpty().toSet()
        else knownLanguages - prefs.getStringSet("hidden", emptySet()).orEmpty())
    val languages = _languages.asStateFlow()
    private fun readProfiles(): List<SourceProfile> = runCatching {
        val array = JSONArray(prefs.getString("profiles", "[]"))
        (0 until array.length()).map { SourceProfile.from(array.getJSONObject(it)) }.distinctBy { it.id }
    }.getOrDefault(emptyList())
    private val _profiles = MutableStateFlow(readProfiles())
    val profiles = _profiles.asStateFlow()
    private val _activeProfile = MutableStateFlow(prefs.getString("activeProfile", null))
    val activeProfile = _activeProfile.asStateFlow()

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
        if (!prefs.contains("profiles")) {
            val original = SourceProfile("original", "Original", _languages.value, _enabled.value)
            _profiles.value = listOf(original)
            _activeProfile.value = original.id
            persistProfiles()
        }
        if (!prefs.contains("enabled")) prefs.edit().putStringSet("enabled", initial)
            .putStringSet("pendingPinned", pinned - initial).remove("pinned").apply()
        else _pending.value = prefs.getStringSet("pendingPinned", emptySet()).orEmpty().toSet().intersect(known) - _enabled.value
    }
    @Synchronized fun setEnabled(name: String, enabled: Boolean) {
        if (name !in known) return
        val next = if (enabled) _enabled.value + name else _enabled.value - name
        _enabled.value = next
        _activeProfile.value = null
        _pending.value = _pending.value - name
        prefs.edit().putStringSet("enabled", next).putStringSet("pendingPinned", _pending.value)
            .remove("activeProfile").apply()
    }
    /** An explicit selection updates only the current profile, keeping the other profiles intact. */
    @Synchronized fun enableInCurrentProfile(names: Set<String>) {
        val next = selection()
        val enabled = next.sources + names.intersect(known)
        val profiles = next.profiles.map { if (it.id == next.active) it.copy(sources = enabled) else it }
        saveSelection(next.copy(sources = enabled, profiles = profiles))
    }
    @Synchronized fun resolvePinned(include: Boolean) {
        val changed = include && (_pending.value - _enabled.value).isNotEmpty()
        if (changed) {
            _enabled.value = _enabled.value + _pending.value
            _activeProfile.value = null
        }
        _pending.value = emptySet()
        prefs.edit().putStringSet("enabled", _enabled.value).remove("pendingPinned").apply {
            if (changed) remove("activeProfile")
        }.apply()
    }
    private fun persistProfiles() {
        val json = JSONArray().apply { _profiles.value.forEach { put(it.json()) } }.toString()
        check(prefs.edit().putString("profiles", json).putString("activeProfile", _activeProfile.value).commit())
    }
    private fun selection() = SourceProfileSelection(_languages.value, _enabled.value, _profiles.value, _activeProfile.value)
    private fun saveSelection(next: SourceProfileSelection, clearPending: Boolean = false) {
        val json = JSONArray().apply { next.profiles.forEach { put(it.json()) } }.toString()
        val edit = prefs.edit().putStringSet("enabled", next.sources).putStringSet("languages", next.languages)
            .putString("profiles", json).putString("activeProfile", next.active)
        if (clearPending) edit.remove("pendingPinned")
        check(edit.commit())
        _enabled.value = next.sources
        _languages.value = next.languages
        _profiles.value = next.profiles
        _activeProfile.value = next.active
        if (clearPending) _pending.value = emptySet()
    }
    @Synchronized fun setLanguages(value: Set<String>) {
        _languages.value = value.toSet()
        _activeProfile.value = null
        check(prefs.edit().putStringSet("languages", value).remove("activeProfile").commit())
    }
    @Synchronized fun saveProfile(id: String?, name: String, languages: Set<String>, sources: Set<String>) {
        val title = name.trim().take(100)
        require(title.isNotEmpty())
        val profile = SourceProfile(id ?: UUID.randomUUID().toString(), title, languages.toSet(), sources.toSet())
        saveSelection(selection().save(profile), clearPending = _activeProfile.value == profile.id)
    }
    @Synchronized fun deleteProfile(id: String) {
        saveSelection(selection().delete(id))
    }
    @Synchronized fun applyProfile(id: String) {
        val current = selection()
        if (current.profiles.any { it.id == id }) saveSelection(current.apply(id), clearPending = true)
    }
    fun exportState() = JSONObject().put("enabled", JSONArray(_enabled.value.sorted()))
        .put("languages", JSONArray(_languages.value.sorted()))
        .put("profiles", JSONArray().apply { _profiles.value.forEach { put(it.json()) } })
        .put("active", _activeProfile.value)
    @Synchronized fun restoreState(o: JSONObject) {
        val state = validateSourceProfiles(o)
        val enabled = state.getJSONArray("enabled")
        val languages = state.getJSONArray("languages")
        fun set(a: JSONArray) = (0 until a.length()).mapTo(linkedSetOf()) { a.getString(it) }
        val e = set(enabled); val l = set(languages)
        val a = state.getJSONArray("profiles")
        val profiles = (0 until a.length()).map { SourceProfile.from(a.getJSONObject(it)) }
        val active = state.optString("active").takeIf { id -> profiles.any { it.id == id } }
        check(prefs.edit().putStringSet("enabled", e).putStringSet("languages", l)
            .putString("profiles", a.toString()).putString("activeProfile", active).remove("pendingPinned").commit())
        _enabled.value = e; _languages.value = l; _profiles.value = profiles; _activeProfile.value = active; _pending.value = emptySet()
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

internal fun validateSourceProfiles(o: JSONObject): JSONObject {
    for (key in listOf("enabled", "languages")) {
        val a = o.getJSONArray(key)
        require(a.length() <= 10000)
        for (i in 0 until a.length()) require(a.getString(i).length <= 200)
    }
    val a = o.getJSONArray("profiles")
    require(a.length() <= 1000)
    val ids = hashSetOf<String>()
    for (i in 0 until a.length()) require(ids.add(SourceProfile.from(a.getJSONObject(i)).id))
    return o
}
