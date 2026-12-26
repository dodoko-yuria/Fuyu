package dev.sakura.app.data


import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// Legacy ID retained for migration and existing update exclusions.
const val UNCATEGORIZED_ID = "uncategorized"
// Keep the v0.32.1 storage ID so visibility and sort preferences survive the return to Uncategorized.
const val ALL_LIBRARY_ID = "all_library"
data class Category(val id: String, val name: String, val sort: Int? = null, val tracking: Boolean = true) {
    val system: Boolean get() = id == ALL_LIBRARY_ID
    val displayName: String get() = if (system) dev.sakura.app.uiText(dev.sakura.app.R.string.category_uncategorized) else name
}

/** Ordered categories and independent novel membership keyed by libraryKey. */
data class CategoriesState(
    val categories: List<Category> = listOf(Category(ALL_LIBRARY_ID, "Uncategorized")),
    val assign: Map<String, Set<String>> = emptyMap(),
    /** Category ID to ordered pinned novel keys. */
    val pins: Map<String, List<String>> = emptyMap(),
    val hidden: Set<String> = emptySet(),
) {
    val visible: List<String> get() = categories.mapNotNull { it.id.takeUnless(hidden::contains) }

    fun membership(key: String): Set<String> = assign[key].orEmpty().ifEmpty { setOf(ALL_LIBRARY_ID) }

    fun defaultCategory(): Set<String> = categories.firstOrNull { !it.system }?.let { setOf(it.id) }.orEmpty()

    fun tracks(key: String, excluded: Set<String>): Boolean {
        val assigned = assign[key].orEmpty()
        if (assigned.isEmpty()) return UNCATEGORIZED_ID !in excluded && ALL_LIBRARY_ID !in excluded
        return categories.any { !it.system && it.id in assigned && it.tracking && it.id !in excluded }
    }

    fun normalized(): CategoriesState {
        val all = categories.firstOrNull { it.system }?.copy(name = "Uncategorized")
            ?: Category(ALL_LIBRARY_ID, "Uncategorized")
        val users = categories.filterNot { it.id in setOf("all", UNCATEGORIZED_ID, ALL_LIBRARY_ID) }.distinctBy { it.id }
        val real = listOf(all) + users
        val ids = users.mapTo(hashSetOf()) { it.id }
        val nextPins = pins.filterKeys { it in ids || it == ALL_LIBRARY_ID }.toMutableMap()
        if (ALL_LIBRARY_ID !in nextPins && UNCATEGORIZED_ID in pins) nextPins[ALL_LIBRARY_ID] = pins.getValue(UNCATEGORIZED_ID)
        val assignments = assign.mapValues { (_, assigned) -> assigned.intersect(ids) }.filterValues { it.isNotEmpty() }
        val validHidden = hidden.intersect(ids + ALL_LIBRARY_ID)
        val safeHidden = if (real.all { it.id in validHidden }) validHidden - ALL_LIBRARY_ID else validHidden
        return copy(categories = real, hidden = safeHidden,
            assign = assignments, pins = nextPins.mapValues { (id, keys) ->
                keys.distinct().filter { key -> if (id == ALL_LIBRARY_ID) assignments[key].isNullOrEmpty() else id in assignments[key].orEmpty() }
            }.filterValues { it.isNotEmpty() })
    }
}

/** Library categories persisted in filesDir/categories.json. */
class CategoryRepository(context: Context) {
    private val file = RepositorySnapshot(File(context.filesDir, "categories.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(load())
    private val writer = ConflatedSnapshotWriter(scope, { _state.value }) { snapshot ->
        file.write(toJson(snapshot).toString())
    }


    internal suspend fun flush() = writer.flush()
    val state: StateFlow<CategoriesState> = _state.asStateFlow()

    fun setHidden(id: String, value: Boolean) = change { s ->
        if (s.categories.none { it.id == id } || value && s.visible == listOf(id)) s
        else s.copy(hidden = if (value) s.hidden + id else s.hidden - id)
    }

    fun add(name: String, sort: Int? = null, tracking: Boolean = true, visible: Boolean = true) {
        val n = name.trim()
        if (n.isEmpty()) return
        val id = UUID.randomUUID().toString()
        change { it.copy(categories = it.categories + Category(id, n, sort?.coerceIn(0, 3), tracking),
            hidden = if (visible) it.hidden else it.hidden + id) }
    }

    fun edit(id: String, name: String, sort: Int, tracking: Boolean, visible: Boolean) = change { s ->
        if (id == ALL_LIBRARY_ID || name.isBlank() || s.categories.none { it.id == id }) return@change s
        s.copy(categories = s.categories.map { if (it.id == id) it.copy(name = name.trim(), sort = sort.coerceIn(0, 3), tracking = tracking) else it },
            hidden = if (visible) s.hidden - id else if (s.visible == listOf(id)) s.hidden else s.hidden + id)
    }

    fun setSort(id: String, sort: Int) = change { s ->
        s.copy(categories = s.categories.map { if (it.id == id) it.copy(sort = sort.coerceIn(0, 3)) else it })
    }

    /** Apply explicit changes only; mixed categories retain individual memberships. */
    fun applyMembership(keys: Collection<String>, changes: Map<String, Boolean>) = change { s ->
        val valid = changes.filterKeys { id -> s.categories.any { it.id == id && !it.system } }
        if (valid.isEmpty()) return@change s
        val assignment = s.assign.toMutableMap()
        for (key in keys) {
            val next = assignment[key].orEmpty().toMutableSet()
            for ((id, add) in valid) if (add) next.add(id) else next.remove(id)
            if (next.isEmpty()) assignment.remove(key) else assignment[key] = next
        }
        s.copy(assign = assignment)
    }

    fun removeFromCategory(id: String, keys: Collection<String>) = applyMembership(keys, mapOf(id to false))

    fun rename(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty() || id == ALL_LIBRARY_ID) return
        change { s -> s.copy(categories = s.categories.map { if (it.id == id) it.copy(name = n) else it }) }
    }

    /** Delete only category membership; keep all books in the library. */
    fun delete(id: String) = change { s ->
        if (id == ALL_LIBRARY_ID) return@change s
        s.copy(
            categories = s.categories.filterNot { it.id == id },
            assign = s.assign.mapValues { (_, ids) -> ids - id }.filterValues { it.isNotEmpty() },
            pins = s.pins - id,
            hidden = s.hidden - id,
        )
    }

    /** Add memberships without removing existing assignments. */
    fun addToCategories(keys: Collection<String>, ids: Set<String>) = change { s ->
        val valid = ids.intersect(s.categories.filterNot { it.system }.mapTo(HashSet()) { it.id })
        if (valid.isEmpty()) return@change s
        s.copy(assign = s.assign + keys.associateWith { k -> s.assign[k].orEmpty() + valid })
    }

    /** Toggle pins within one category. */
    fun togglePin(categoryId: String, keys: List<String>) = change { s ->
        if (s.categories.none { it.id == categoryId }) return@change s
        val cur = s.pins[categoryId].orEmpty()
        val next = if (keys.all { it in cur }) cur - keys.toSet() else keys + cur.filter { it !in keys }
        s.copy(pins = if (next.isEmpty()) s.pins - categoryId else s.pins + (categoryId to next))
    }

    /** Reorder user categories without moving the fixed global tab. */
    fun move(id: String, delta: Int) = change { s ->
        val list = s.categories.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i <= 0 || j !in 1..list.lastIndex) return@change s
        list.add(j, list.removeAt(i))
        s.copy(categories = list)
    }

    fun setForNovel(pluginId: String, path: String, ids: Set<String>) = change { s ->
        val k = libraryKey(pluginId, path)
        val valid = ids.intersect(s.categories.filterNot { it.system }.mapTo(HashSet()) { it.id })
        s.copy(assign = if (valid.isEmpty()) s.assign - k else s.assign + (k to valid))
    }

    internal fun forgetNovel(key: String) = change { s ->
        s.copy(assign = s.assign - key, pins = s.pins.mapValues { (_, keys) -> keys.filterNot { it == key } }.filterValues { it.isNotEmpty() })
    }

    private fun change(f: (CategoriesState) -> CategoriesState) {
        _state.updateRepository { f(it).normalized() }
        writer.request()
    }

    private fun toJson(s: CategoriesState): JSONObject = JSONObject()
        .put("hidden", JSONArray(s.hidden.toList()))
        .put("c", JSONArray(s.categories.map { JSONObject().put("i", it.id).put("n", it.name).put("sort", it.sort ?: JSONObject.NULL).put("tracking", it.tracking) }))
        .put("a", JSONObject().also { o -> s.assign.forEach { (k, ids) -> o.put(k, JSONArray(ids.toList())) } })
        .put("p", JSONObject().also { o -> s.pins.forEach { (k, keys) -> o.put(k, JSONArray(keys)) } })

    private fun load(): CategoriesState {
        return file.read(CategoriesState()) { text ->
            val o = JSONObject(text)
            val c = o.optJSONArray("c")
            val categories = (0 until (c?.length() ?: 0)).map { i -> c!!.getJSONObject(i).let { Category(it.getString("i"), it.getString("n"), if (it.isNull("sort")) null else it.getInt("sort").coerceIn(0, 3), it.optBoolean("tracking", true)) } }
            val a = o.optJSONObject("a")
            val assign = a?.keys()?.asSequence()?.associateWith { k ->
                val arr = a.getJSONArray(k)
                (0 until arr.length()).map { arr.getString(it) }.toSet()
            }.orEmpty()
            val p = o.optJSONObject("p")
            val pins = p?.keys()?.asSequence()?.associateWith { k ->
                val arr = p.getJSONArray(k)
                (0 until arr.length()).map { arr.getString(it) }
            }.orEmpty()
            val hidden = o.optJSONArray("hidden") ?: JSONArray()
            CategoriesState(
                categories, assign, pins, (0 until hidden.length()).map { hidden.getString(it) }.toSet(),
            ).normalized()
        }
    }

}
