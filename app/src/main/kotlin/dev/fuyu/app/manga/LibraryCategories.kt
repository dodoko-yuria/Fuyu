// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.LibraryCategoryPinRow
import dev.fuyu.app.data.LibraryCategoryRow
import dev.fuyu.app.data.LibraryCategoryMembershipRow
import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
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
    private val app = context.applicationContext
    private val scope = AppPreferences.preferenceScope(context)
    private val prefs = context.roomPreferences("fuyu_library_categories")
    private val migrations = context.roomPreferences("__fuyu_migrations")
    private val dao = AppPreferences.database(app).categories()
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()

    private fun parse(raw: String): Pair<CategoryState, Boolean> {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return CategoryState() to false
        var complete = true
        val list = when {
            !json.has("categories") -> JSONArray()
            json.optJSONArray("categories") != null -> json.getJSONArray("categories")
            else -> {
                complete = false
                JSONArray()
            }
        }
        val decoded = (0 until list.length()).mapNotNull { index ->
            runCatching {
                val category = list.getJSONObject(index)
                val id = category.getString("id")
                LibraryCategory(id, category.optString("name"),
                    LibrarySort.entries.find { it.name == category.optString("sort") } ?: LibrarySort.RECENT,
                    category.optBoolean("visible", true), category.optBoolean("tracking", true))
            }.getOrElse {
                complete = false
                null
            }
        }
        if (decoded.distinctBy { it.id }.size != decoded.size) complete = false
        if (decoded.any { !it.system && it.name.isBlank() }) complete = false
        val users = decoded.distinctBy { it.id }
        val system = users.find { it.system }?.copy(name = "") ?: LibraryCategory(UNCATEGORIZED)
        val categories = listOf(system) + users.filterNot { it.system || it.name.isBlank() }
        val valid = categories.filterNot { it.system }.mapTo(hashSetOf()) { it.id }

        fun objectValue(name: String): JSONObject? = when {
            !json.has(name) -> null
            json.optJSONObject(name) != null -> json.getJSONObject(name)
            else -> {
                complete = false
                null
            }
        }

        val assignmentJson = objectValue("assignments")
        val assignments = assignmentJson?.keys()?.asSequence()?.mapNotNull { key ->
            val array = assignmentJson.optJSONArray(key)
            if (array == null) {
                complete = false
                return@mapNotNull null
            }
            val ids = (0 until array.length()).mapNotNull { index ->
                runCatching { array.getString(index) }.getOrElse {
                    complete = false
                    null
                }
            }
            if (ids.any { it !in valid }) complete = false
            key to ids.filter { it in valid }.toSet()
        }?.toMap().orEmpty().filterValues { it.isNotEmpty() }
        val pinsJson = objectValue("pins")
        val categoryIds = categories.mapTo(hashSetOf()) { it.id }
        val pins = pinsJson?.keys()?.asSequence()?.mapNotNull { key ->
            val array = pinsJson.optJSONArray(key)
            if (array == null) {
                complete = false
                return@mapNotNull null
            }
            if (key !in categoryIds) complete = false
            val keys = (0 until array.length()).mapNotNull { index ->
                runCatching { array.getString(index) }.getOrElse {
                    complete = false
                    null
                }
            }
            key to keys.distinct()
        }?.filter { it.first in categoryIds }?.toMap().orEmpty()
        val visibleCategories = if (categories.none { it.visible }) {
            categories.map { if (it.system) it.copy(visible = true) else it }
        } else categories
        return CategoryState(visibleCategories, assignments, pins) to complete
    }

    fun validateState(raw: String) {
        require(parse(raw).second) { "Invalid category state" }
    }

    private fun load(): CategoryState {
        if (!migrations.getBoolean("categories_relational_v1", false)) {
            val raw = prefs.getString("state", "{}") ?: "{}"
            val (parsed, fullyParsed) = parse(raw)
            check(AppPreferences.commitDatabaseWrite {
                dao.replace(scope, parsed.categoryRows(), parsed.membershipRows(), parsed.pinRows())
            }) { "Could not migrate library categories to Room" }
            check(migrations.edit().putBoolean("categories_relational_v1", true).commit()) {
                "Could not mark category migration complete"
            }
            if (fullyParsed) {
                check(prefs.edit().remove("state").commit()) { "Could not retire the old category snapshot" }
            }
        }
        return readState()
    }

    private fun readState(): CategoryState {
        check(AppPreferences.awaitWrites()) { "Could not wait for category writes" }
        return runBlocking(Dispatchers.IO) {
            val categories = dao.categories(scope)
            val memberships = dao.memberships(scope)
            val pins = dao.pins(scope)
            val ordered = categories.map {
                LibraryCategory(
                    id = it.categoryId,
                    name = it.name,
                    sort = LibrarySort.entries.find { sort -> sort.name == it.sort } ?: LibrarySort.RECENT,
                    visible = it.visible,
                    tracking = it.tracking,
                )
            }
            val valid = ordered.filterNot { it.system }.mapTo(hashSetOf()) { it.id }
            val assignments = memberships.asSequence()
                .filter { it.categoryId in valid }
                .groupBy({ it.mangaKey }, { it.categoryId })
                .mapValues { (_, ids) -> ids.toSet() }
            val pinGroups = pins.groupBy { it.categoryId }.mapValues { (_, rows) ->
                rows.sortedBy { it.sortOrder }.map { it.mangaKey }
            }
            val withSystem = if (ordered.any { it.system }) ordered else listOf(LibraryCategory(UNCATEGORIZED)) + ordered
            CategoryState(
                if (withSystem.none { it.visible }) withSystem.map { if (it.system) it.copy(visible = true) else it } else withSystem,
                assignments,
                pinGroups,
            )
        }
    }

    private fun CategoryState.categoryRows() = categories.mapIndexed { index, category ->
        LibraryCategoryRow(scope, category.id, category.name, category.sort.name, category.visible, category.tracking, index)
    }

    private fun CategoryState.membershipRows() = assignments.flatMap { (key, ids) ->
        ids.map { categoryId -> LibraryCategoryMembershipRow(scope, key, categoryId) }
    }

    private fun CategoryState.pinRows() = pins.flatMap { (categoryId, keys) ->
        keys.distinct().mapIndexed { index, key -> LibraryCategoryPinRow(scope, categoryId, key, index) }
    }

    private fun save(next: CategoryState, wait: Boolean = false) {
        val categories = next.categoryRows()
        val memberships = next.membershipRows()
        val pins = next.pinRows()
        val write: suspend () -> Unit = { dao.replace(scope, categories, memberships, pins) }
        if (wait) check(AppPreferences.commitDatabaseWrite(write)) { "Could not save library categories" }
        else AppPreferences.enqueueDatabaseWrite(write)
    }

    fun backupState(): String = serializeState(state.value)

    @Synchronized
    fun restoreState(raw: String) {
        val next = parse(raw).first
        save(next, wait = true)
        _state.value = next
    }

    @Synchronized fun reload() { _state.value = readState() }

    @Synchronized
    private fun change(transform: (CategoryState) -> CategoryState) {
        val next = transform(_state.value)
        if (next == _state.value) return
        save(next)
        _state.value = next
    }

    private fun serializeState(state: CategoryState) = JSONObject().apply {
        put("categories", JSONArray().apply {
            state.categories.forEach { category ->
                put(JSONObject().put("id", category.id).put("name", category.name).put("sort", category.sort.name)
                    .put("visible", category.visible).put("tracking", category.tracking))
            }
        })
        put("assignments", JSONObject().apply {
            state.assignments.forEach { (key, ids) -> put(key, JSONArray(ids.toList())) }
        })
        put("pins", JSONObject().apply {
            state.pins.forEach { (id, keys) -> put(id, JSONArray(keys)) }
        })
    }.toString()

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
