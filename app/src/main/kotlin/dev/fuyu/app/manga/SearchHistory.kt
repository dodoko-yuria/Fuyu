// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import org.json.JSONArray

internal fun rememberQuery(previous: List<String>, input: String, limit: Int = 30): List<String> {
    val value = input.trim().replace(Regex("\\s+"), " ").take(2048)
    if (value.isBlank()) return previous
    return (listOf(value) + previous.filterNot { searchIdentity(it) == searchIdentity(value) }).take(limit)
}
internal fun removeQuery(previous: List<String>, query: String) =
    previous.filterNot { searchIdentity(it) == searchIdentity(query) }
internal fun searchScopeKey(source: String?) = source?.let { "source:$it" } ?: "global"
internal fun <T> randomCatalogItem(items: List<T>, random: kotlin.random.Random = kotlin.random.Random.Default, eligible: (T) -> Boolean): T? =
    items.filter(eligible).randomOrNull(random)

/** Search scopes are independent of reading history and source selection. */
internal class SearchHistory(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_title_queries", Context.MODE_PRIVATE)
    private val legacy = context.getSharedPreferences("fuyu_search", Context.MODE_PRIVATE)
    private fun scope(source: String?) = searchScopeKey(source)
    @Synchronized fun list(source: String?): List<String> {
        val key = scope(source)
        if (source == null && !prefs.contains(key) && legacy.contains("history")) {
            val old = legacy.getString("history", "").orEmpty().lineSequence().toList().asReversed()
                .fold(emptyList<String>()) { a, q -> rememberQuery(a, q) }
            save(key, old)
            legacy.edit().remove("history").apply()
        }
        return runCatching {
            val a = JSONArray(prefs.getString(key, "[]"))
            (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() }.take(30)
        }.getOrDefault(emptyList())
    }
    private fun save(key: String, values: List<String>) {
        prefs.edit().putString(key, JSONArray(values).toString()).apply()
    }
    @Synchronized fun record(source: String?, query: String) = save(scope(source), rememberQuery(list(source), query))
    @Synchronized fun remove(source: String?, query: String) =
        save(scope(source), removeQuery(list(source), query))
    @Synchronized fun clear(source: String?) { save(scope(source), emptyList()) }
}
