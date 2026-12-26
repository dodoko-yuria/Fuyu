package dev.sakura.app.ui.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.plugin.NovelItem
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class BrowseState(
    val title: String = "",
    val items: List<NovelItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val endReached: Boolean = false,
    val imageHeaders: Map<String, String> = emptyMap(),
    /** Схема фильтров плагина с текущими значениями; null — у источника фильтров нет. */
    val filters: JSONObject? = null,
    val restoring: Boolean = false,
)

class BrowseViewModel(private val handle: SavedStateHandle, private val repo: PluginRepository) : ViewModel() {
    val pluginId: String = checkNotNull(handle["pluginId"])

    private val restoredFilters = handle.get<String>("filters")?.let { runCatching { JSONObject(it) }.getOrNull() }
    private val _state = MutableStateFlow(BrowseState(query = handle["query"] ?: "", restoring = (handle.get<Int>("loadedPages") ?: 0) > 0))
    val state: StateFlow<BrowseState> = _state.asStateFlow()

    private var plugin: PluginRepository.CatalogSource? = null
    private var page = 1
    private var restorePages = handle.get<Int>("loadedPages") ?: 0
    private var job: Job? = null

    init { loadMore() }

    fun search(q: String) {
        handle["query"] = q.trim()
        job?.cancel()
        page = 1
        restorePages = 0
        handle["loadedPages"] = 0
        _state.update { it.copy(items = emptyList(), loading = false, error = null, endReached = false, query = q.trim(), restoring = false) }
        loadMore()
    }

    /** Применяет выбранные фильтры и загружает каталог заново. */
    fun applyFilters(f: JSONObject) {
        handle["query"] = ""
        handle["filters"] = JSONObject().also { values ->
            f.keys().forEach { key -> f.optJSONObject(key)?.let { option -> if (option.has("value")) values.put(key, option.get("value")) } }
        }.toString()
        job?.cancel()
        page = 1
        restorePages = 0
        handle["loadedPages"] = 0
        _state.update { it.copy(items = emptyList(), loading = false, error = null, endReached = false, query = "", filters = f, restoring = false) }
        loadMore()
    }

    /** Возвращает фильтры, как их задал сам плагин. */
    fun resetFilters() {
        val def = plugin?.defaultFilters()?.takeIf { it.length() > 0 } ?: return
        applyFilters(def)
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.endReached) return
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val p = plugin ?: repo.load(pluginId).also { loaded ->
                    plugin = loaded
                    val def = loaded.defaultFilters()
                    restoredFilters?.let { values ->
                        for (key in values.keys()) def.optJSONObject(key)?.put("value", values.get(key))
                    }
                    _state.update { st ->
                        st.copy(title = loaded.meta.name, imageHeaders = loaded.meta.imageHeaders, filters = st.filters ?: def.takeIf { it.length() > 0 })
                    }
                }
                val query = _state.value.query
                val result = if (query.isEmpty()) p.popularNovels(page, _state.value.filters ?: p.defaultFilters()) else p.searchNovels(query, page)
                val known = _state.value.items.mapTo(HashSet()) { it.path }
                val fresh = result.filter { known.add(it.path) }
                page++
                handle["loadedPages"] = page - 1
                _state.update { it.copy(items = it.items + fresh, loading = false, endReached = fresh.isEmpty(), imageHeaders = p.meta.imageHeaders, restoring = fresh.isNotEmpty() && page <= restorePages) }
                if (page <= restorePages && fresh.isNotEmpty()) loadMore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = e.message ?: e.toString(), restoring = false) }
            }
        }
    }
}
