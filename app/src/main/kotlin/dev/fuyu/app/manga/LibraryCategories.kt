// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val UNCATEGORIZED = "uncategorized"

internal enum class LibrarySort { RECENT, TITLE, PROGRESS, ADDED }
internal enum class LibraryFilter { ALL, UNREAD, FINISHED, NOT_FINISHED, DOWNLOADED, NOT_DOWNLOADED }

internal data class LibraryCategory(
    val id: String,
    val name: String = "",
    val sort: LibrarySort = LibrarySort.RECENT,
    val visible: Boolean = true,
    val tracking: Boolean = true,
) {
    val system: Boolean get() = id == UNCATEGORIZED
}

internal data class CategoryState(
    val categories: List<LibraryCategory> = listOf(LibraryCategory(UNCATEGORIZED)),
    val assignments: Map<String, Set<String>> = emptyMap(),
    val pins: Map<String, List<String>> = emptyMap(),
) {
    fun membership(key: String): Set<String> = assignments[key].orEmpty().ifEmpty { setOf(UNCATEGORIZED) }
    val visible: List<LibraryCategory> get() = categories.filter { it.visible }
    fun shouldTrack(key: String): Boolean = categories.any { it.id in membership(key) && it.tracking }
}

/** Categories and memberships are independent of manga metadata. Deleting a category keeps its manga. */
internal class LibraryCategories(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_library_categories", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()

    private fun load(): CategoryState = runCatching {
        val json = JSONObject(prefs.getString("state", "{}") ?: "{}")
        val list = json.optJSONArray("categories") ?: JSONArray()
        val users = (0 until list.length()).mapNotNull { i ->
            runCatching {
                val c = list.getJSONObject(i)
                val id = c.getString("id")
                LibraryCategory(id, c.optString("name"),
                    LibrarySort.entries.find { it.name == c.optString("sort") } ?: LibrarySort.RECENT,
                    c.optBoolean("visible", true), c.optBoolean("tracking", true))
            }.getOrNull()
        }.distinctBy { it.id }
        val system = users.find { it.system }?.copy(name = "") ?: LibraryCategory(UNCATEGORIZED)
        val categories = listOf(system) + users.filterNot { it.system || it.name.isBlank() }
        val valid = categories.filterNot { it.system }.mapTo(hashSetOf()) { it.id }
        val a = json.optJSONObject("assignments")
        val assignments = a?.keys()?.asSequence()?.associateWith { key ->
            val ids = a.optJSONArray(key) ?: JSONArray()
            (0 until ids.length()).map { ids.optString(it) }.filter { it in valid }.toSet()
        }.orEmpty().filterValues { it.isNotEmpty() }
        val pinsJson = json.optJSONObject("pins")
        val categoryIds = categories.mapTo(hashSetOf()) { it.id }
        val pins = pinsJson?.keys()?.asSequence()?.filter { it in categoryIds }?.associateWith { key ->
            val arr = pinsJson.optJSONArray(key) ?: JSONArray()
            (0 until arr.length()).map { arr.optString(it) }.distinct()
        }.orEmpty()
        CategoryState(if (categories.none { it.visible }) categories.map { if (it.system) it.copy(visible = true) else it } else categories, assignments, pins)
    }.getOrDefault(CategoryState())

    @Synchronized fun reload() { _state.value = load() }

    @Synchronized
    private fun change(transform: (CategoryState) -> CategoryState) {
        val next = transform(_state.value)
        val categories = JSONArray().apply {
            next.categories.forEach { c ->
                put(JSONObject().put("id", c.id).put("name", c.name).put("sort", c.sort.name).put("visible", c.visible).put("tracking", c.tracking))
            }
        }
        val assignments = JSONObject().apply {
            next.assignments.forEach { (key, ids) -> put(key, JSONArray(ids.toList())) }
        }
        val pins = JSONObject().apply { next.pins.forEach { (id, keys) -> put(id, JSONArray(keys)) } }
        prefs.edit().putString("state", JSONObject().put("categories", categories).put("assignments", assignments).put("pins", pins).toString()).apply()
        _state.value = next
    }

    fun save(id: String?, name: String, sort: LibrarySort, visible: Boolean, tracking: Boolean = true) = change { s ->
        if (id == null) {
            if (name.isBlank()) s else s.copy(categories = s.categories + LibraryCategory(UUID.randomUUID().toString(), name.trim(), sort, visible, tracking))
        } else {
            val current = s.categories.find { it.id == id } ?: return@change s
            val canHide = s.categories.any { it.id != id && it.visible }
            val updated = current.copy(name = if (current.system) "" else name.trim().ifBlank { current.name },
                sort = sort, visible = visible || !canHide, tracking = tracking)
            s.copy(categories = s.categories.map { if (it.id == id) updated else it })
        }
    }

    fun delete(id: String) = change { s ->
        if (id == UNCATEGORIZED) s else s.copy(
            categories = s.categories.filterNot { it.id == id },
            assignments = s.assignments.mapValues { (_, ids) -> ids - id }.filterValues { it.isNotEmpty() },
            pins = s.pins - id,
        )
    }

    fun move(id: String, delta: Int) = change { s ->
        val list = s.categories.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        val to = from + delta
        if (from <= 0 || to !in 1..list.lastIndex) s else {
            list.add(to, list.removeAt(from))
            s.copy(categories = list)
        }
    }

    fun assign(key: String, ids: Set<String>) = change { s ->
        val valid = ids.intersect(s.categories.filterNot { it.system }.mapTo(hashSetOf()) { it.id })
        val membership = valid.ifEmpty { setOf(UNCATEGORIZED) }
        val pins = s.pins.mapValues { (id, keys) -> if (id in membership) keys else keys - key }.filterValues { it.isNotEmpty() }
        s.copy(assignments = if (valid.isEmpty()) s.assignments - key else s.assignments + (key to valid), pins = pins)
    }

    fun togglePin(category: String, key: String) = change { s ->
        if (s.categories.none { it.id == category } || category !in s.membership(key)) return@change s
        val current = s.pins[category].orEmpty()
        val next = if (key in current) current - key else listOf(key) + current
        s.copy(pins = if (next.isEmpty()) s.pins - category else s.pins + (category to next))
    }

    fun restoreMembership(keys: Set<String>, previous: CategoryState) = change { current ->
        val valid = current.categories.mapTo(hashSetOf()) { it.id }
        val assignments = current.assignments.toMutableMap()
        keys.forEach { key ->
            val ids = previous.assignments[key].orEmpty().filterTo(hashSetOf()) { it in valid }
            if (ids.isEmpty()) assignments.remove(key) else assignments[key] = ids
        }
        val pins = current.pins.toMutableMap()
        previous.pins.forEach { (category, old) ->
            if (category in valid) {
                val list = pins[category].orEmpty().filterNot { it in keys }.toMutableList()
                old.forEachIndexed { index, key ->
                    if (key in keys && (category in assignments[key].orEmpty() ||
                        category == UNCATEGORIZED && assignments[key].isNullOrEmpty())) {
                        list.add(index.coerceAtMost(list.size), key)
                    }
                }
                pins[category] = list.distinct()
            }
        }
        current.copy(assignments = assignments, pins = pins)
    }

    fun forget(key: String) = change { s ->
        s.copy(assignments = s.assignments - key,
            pins = s.pins.mapValues { (_, keys) -> keys - key }.filterValues { it.isNotEmpty() })
    }
}

internal fun sortLibrary(entries: List<ShelfEntry>, sort: LibrarySort): List<ShelfEntry> {
    val recent = entries.sortedByDescending { maxOf(it.lastRead, it.addedAt) }
    return when (sort) {
        LibrarySort.RECENT -> recent
        LibrarySort.TITLE -> recent.sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
        LibrarySort.PROGRESS -> recent.sortedByDescending { it.progress }
        LibrarySort.ADDED -> recent.sortedByDescending { it.addedAt }
    }
}

internal fun filterLibrary(entries: List<ShelfEntry>, filter: LibraryFilter, downloaded: Set<String> = emptySet()): List<ShelfEntry> = entries.filter {
    when (filter) {
        LibraryFilter.DOWNLOADED -> it.key in downloaded
        LibraryFilter.NOT_DOWNLOADED -> it.key !in downloaded
        LibraryFilter.ALL -> true
        LibraryFilter.UNREAD -> it.chapterCount > it.completedChapters.size
        LibraryFilter.FINISHED -> it.chapterCount > 0 && it.completedChapters.size >= it.chapterCount
        LibraryFilter.NOT_FINISHED -> it.chapterCount == 0 || it.completedChapters.size < it.chapterCount
    }
}
