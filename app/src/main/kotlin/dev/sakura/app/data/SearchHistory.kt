package dev.sakura.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Only explicitly submitted queries, never text typed but not submitted. Device-local. */
class SearchHistory(context: Context) {
    private val prefs = context.getSharedPreferences("sakura_search_history", Context.MODE_PRIVATE)
    private val _queries = MutableStateFlow(runCatching {
        val a = JSONArray(prefs.getString("queries", "[]") ?: "[]")
        List(a.length()) { a.getString(it) }.filter { it.isNotBlank() }.take(50)
    }.getOrDefault(emptyList()))
    val queries = _queries.asStateFlow()

    fun record(query: String) {
        val term = query.trim().take(500)
        if (term.isNotBlank()) save((listOf(term) + _queries.value.filterNot { it.equals(term, true) }).take(50))
    }

    fun clear() = save(emptyList())

    private fun save(values: List<String>) {
        _queries.value = values
        prefs.edit().putString("queries", JSONArray(values).toString()).apply()
    }
}
