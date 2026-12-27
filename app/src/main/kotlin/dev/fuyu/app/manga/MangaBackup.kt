// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Only reading data is included. Network credentials and application preferences are excluded. */
internal class MangaBackup(
    context: Context,
    private val shelf: MangaShelf,
    private val categories: LibraryCategories,
    private val bookmarks: MangaBookmarks,
    private val updates: MangaUpdates,
    private val overrides: MangaOverrides,
) {
    private val app = context.applicationContext
    private val names = listOf("fuyu_shelf", "fuyu_library_categories", "fuyu_manga_positions", "fuyu_bookmarks", "fuyu_updates", "fuyu_overrides")
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun export(): String = JSONObject().put("format", 1).put("sections", JSONObject().apply {
        names.forEach { name -> put(name, JSONObject().apply {
            when (name) {
                names[0], names[3] -> put("entries", "[]")
                names[1] -> put("state", "{}")
                names[4] -> put("events", "[]")
            }
            if (name == names[5]) put("entries", overrides.exportMetadata().toString())
            else prefs(name).all.forEach { (key, value) -> put(key, value) }
        }) }
    }).toString()

    fun validate(raw: String): Map<String, Map<String, Any>> {
        val root = JSONObject(raw)
        require(root.getInt("format") == 1)
        val sections = root.getJSONObject("sections")
        fun jsonString(section: String, key: String, array: Boolean): String {
            val value = sections.getJSONObject(section).getString(key)
            if (array) JSONArray(value) else JSONObject(value)
            return value
        }
        val shelfJson = jsonString(names[0], "entries", true)
        val entries = JSONArray(shelfJson)
        for (i in 0 until entries.length()) ShelfEntry.from(entries.getJSONObject(i))
        val cats = jsonString(names[1], "state", false)
        val marks = jsonString(names[3], "entries", true)
        val markArray = JSONArray(marks)
        for (i in 0 until markArray.length()) {
            val item = markArray.getJSONObject(i)
            ShelfEntry.from(item.getJSONObject("entry")); item.getLong("chapterId"); item.getString("chapterTitle")
        }
        val events = jsonString(names[4], "events", true)
        val eventArray = JSONArray(events)
        for (i in 0 until eventArray.length()) {
            val item = eventArray.getJSONObject(i)
            item.getString("key"); item.getInt("count"); item.getLong("time")
        }
        val positions = sections.getJSONObject(names[2])
        val positionValues = mutableMapOf<String, Any>()
        val pattern = Regex("(last|page):[0-9a-f]{64}")
        for (key in positions.keys()) {
            when {
                key == "mode" -> {
                    val mode = positions.getString(key)
                    require(MangaReaderMode.entries.any { it.name == mode })
                    positionValues[key] = mode
                }
                key == "crop" -> positionValues[key] = positions.getBoolean(key)
                pattern.matches(key) && key.startsWith("last:") -> positionValues[key] = positions.getLong(key)
                pattern.matches(key) -> positionValues[key] = positions.getInt(key).coerceAtLeast(0)
                else -> error("Unknown position key")
            }
        }
        val metadata = sections.optJSONObject(names[5])?.let {
            overrides.prepareRestore(JSONObject(it.getString("entries")))
        } ?: prefs(names[5]).getString("entries", "{}") ?: "{}"
        return mapOf(names[5] to mapOf("entries" to metadata), names[0] to mapOf("entries" to shelfJson), names[1] to mapOf("state" to cats),
            names[2] to positionValues, names[3] to mapOf("entries" to marks), names[4] to mapOf("events" to events))
    }

    private fun write(name: String, values: Map<String, Any?>): Boolean {
        val edit = prefs(name).edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                else -> error("Unsupported preference")
            }
        }
        return edit.commit()
    }

    @Synchronized
    fun restore(data: Map<String, Map<String, Any>>) {
        require(data.keys == names.toSet())
        val previous = names.associateWith { prefs(it).all }
        try {
            names.forEach { check(write(it, data.getValue(it))) { "Could not save backup" } }
        } catch (e: Exception) {
            names.forEach { runCatching { write(it, previous.getValue(it)) } }
            throw e
        } finally {
            shelf.reload(); categories.reload(); bookmarks.reload(); updates.reload(); overrides.reload()
        }
    }
}
