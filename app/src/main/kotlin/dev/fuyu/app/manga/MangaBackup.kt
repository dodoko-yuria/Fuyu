// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class BackupGroup { LIBRARY, READING, EDITS, COVERS, SETTINGS }

/** Reading data and preferences only. Network credentials and downloaded pages are never included. */
internal class MangaBackup(
    context: Context,
    private val shelf: MangaShelf,
    private val categories: LibraryCategories,
    private val bookmarks: MangaBookmarks,
    private val updates: MangaUpdates,
    private val overrides: MangaOverrides,
    private val stats: MangaReadingStats,
    private val onRestored: () -> Unit = {},
    private val sources: () -> MangaSourceSelection,
) {
    private val app = context.applicationContext
    private val sections = mapOf(
        "fuyu_shelf" to BackupGroup.LIBRARY, "fuyu_library_categories" to BackupGroup.LIBRARY,
        "fuyu_manga_positions" to BackupGroup.READING, "fuyu_bookmarks" to BackupGroup.READING,
        "fuyu_cover_backup" to BackupGroup.COVERS, "fuyu_updates" to BackupGroup.READING, "fuyu_reading_stats" to BackupGroup.READING, "fuyu_overrides" to BackupGroup.EDITS,
        "fuyu_title_preferences" to BackupGroup.SETTINGS, "fuyu_catalog_preferences" to BackupGroup.SETTINGS,
        "fuyu_source_profiles" to BackupGroup.SETTINGS, "fuyu_theme" to BackupGroup.SETTINGS,
        "fuyu_opds" to BackupGroup.SETTINGS,
        "fuyu_reader_preferences" to BackupGroup.SETTINGS, "fuyu_recommendation_preferences" to BackupGroup.SETTINGS,
    )
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun groups(data: Map<String, Map<String, Any>>) = data.keys.mapNotNullTo(mutableSetOf()) { sections[it] }

    fun export(groups: Set<BackupGroup> = BackupGroup.entries.toSet()): String =
        JSONObject().put("format", 2).put("sections", JSONObject().apply {
            sections.filterValues { it in groups }.keys.forEach { name ->
                put(name, JSONObject().apply {
                    if (name == "fuyu_source_profiles") put("state", sources().exportState().toString())
                    else if (name == "fuyu_bookmarks") put("entries", MangaBookmarks.backup(bookmarks.entries.value))
                    else if (name == "fuyu_cover_backup") put("entries", overrides.exportCovers().toString())
                    else if (name == "fuyu_overrides") put("entries", overrides.exportMetadata().toString())
                    else {
                        when (name) {
                            "fuyu_opds" -> put("catalogues", "[]")
                            "fuyu_shelf" -> put("entries", "[]")
                            "fuyu_library_categories" -> put("state", "{}")
                            "fuyu_updates" -> put("events", "[]")
                            "fuyu_reader_preferences", "fuyu_recommendation_preferences" -> put("settings", "{}")
                            "fuyu_reading_stats" -> put("entries", "{}")
                        }
                        prefs(name).all.forEach { (key, value) -> if (value != null) put(key, value) }
                    }
                })
            }
        }).toString()

    fun validate(raw: String): Map<String, Map<String, Any>> {
        val root = JSONObject(raw)
        require(root.getInt("format") in 1..2)
        val input = root.getJSONObject("sections")
        val result = mutableMapOf<String, Map<String, Any>>()
        for (name in input.keys()) {
            require(name in sections)
            val section = input.getJSONObject(name)
            fun string(key: String) = section.getString(key)
            fun array(key: String) = string(key).also { JSONArray(it) }
            result[name] = when (name) {
                "fuyu_theme" -> dev.fuyu.app.data.restoreThemeSettings(section)
                "fuyu_opds" -> mapOf("catalogues" to dev.fuyu.app.manga.opds.validateCatalogues(string("catalogues")))
                "fuyu_source_profiles" -> mapOf("state" to string("state").also { validateSourceProfiles(JSONObject(it)) })
                "fuyu_shelf" -> {
                    val rawEntries = array("entries")
                    val entries = JSONArray(rawEntries)
                    for (i in 0 until entries.length()) ShelfEntry.from(entries.getJSONObject(i))
                    mapOf("entries" to rawEntries)
                }
                "fuyu_library_categories" -> mapOf("state" to string("state").also { JSONObject(it) })
                "fuyu_bookmarks" -> {
                    val rawEntries = array("entries")
                    val entries = JSONArray(rawEntries)
                    for (i in 0 until entries.length()) {
                        val item = entries.getJSONObject(i)
                        MangaBookmark.from(item)
                    }
                    mapOf("entries" to rawEntries)
                }
                "fuyu_updates" -> {
                    val rawEvents = array("events")
                    val events = JSONArray(rawEvents)
                    for (i in 0 until events.length()) {
                        val item = events.getJSONObject(i)
                        item.getString("key"); item.getInt("count"); item.getLong("time")
                    }
                    mapOf("events" to rawEvents)
                }
                "fuyu_cover_backup" -> mapOf("entries" to string("entries").also { rawCovers ->
                    val covers = JSONObject(rawCovers)
                    for (key in covers.keys()) {
                        require(key.matches(Regex("[0-9a-f]{64}")) && covers.getString(key).length <= 28_000_000)
                    }
                })
                "fuyu_overrides" -> mapOf("entries" to overrides.prepareRestore(JSONObject(string("entries"))))
                "fuyu_manga_positions" -> buildMap<String, Any> {
                    val pattern = Regex("(last|page|offset|progress):[0-9a-f]{64}")
                    for (key in section.keys()) when {
                        key == "mode" -> {
                            val mode = section.getString(key)
                            require(MangaReaderMode.entries.any { it.name == mode })
                            put(key, mode)
                        }
                        key == "crop" || key == "autoMode" -> put(key, section.getBoolean(key))
                        pattern.matches(key) && key.startsWith("last:") -> put(key, section.getLong(key))
                        pattern.matches(key) && (key.startsWith("offset:") || key.startsWith("progress:")) -> put(key, section.getDouble(key).coerceIn(0.0, 1.0).toFloat())
                        pattern.matches(key) -> put(key, section.getInt(key).coerceAtLeast(0))
                        else -> error("Unknown position key")
                    }
                }
                "fuyu_reading_stats" -> buildMap<String, Any> {
                    put("entries", string("entries").also { raw ->
                    val stats = JSONObject(raw)
                    for (key in stats.keys()) {
                        val item = stats.getJSONObject(key)
                        java.time.LocalDate.parse(item.getString("day"))
                        require(item.getString("key").matches(Regex("[0-9a-f]{64}")))
                        require(item.getLong("millis") >= 0 && item.getInt("chapters") >= 0)
                    }
                    })
                    if (section.has("completed")) put("completed", string("completed").also { raw ->
                        val identities = JSONObject(raw)
                        val keyPattern = Regex("[0-9a-f]{64}")
                        val tokenPattern = Regex("[0-9a-f]{64}:-?[0-9]+")
                        for (key in identities.keys()) {
                            require(key.matches(keyPattern))
                            val ids = identities.getJSONArray(key)
                            for (i in 0 until ids.length()) require(ids.getString(i).matches(tokenPattern))
                        }
                    })
                }
                "fuyu_recommendation_preferences" -> mapOf("settings" to string("settings").also { JSONObject(it) })
                "fuyu_reader_preferences" -> mapOf("settings" to string("settings").also { JSONObject(it) })
                "fuyu_title_preferences", "fuyu_catalog_preferences" -> buildMap<String, Any> {
                    for (key in section.keys()) {
                        require(if (name == "fuyu_title_preferences") key.matches(Regex("[0-9a-f]{64}"))
                            else key.matches(Regex("[A-Za-z0-9_]{1,120}")))
                        val value = section.getString(key)
                        require(value.length <= 65536)
                        JSONObject(value)
                        put(key, value)
                    }
                }
                else -> error("Unknown section")
            }
        }
        require(result.isNotEmpty())
        return result
    }

    private fun write(name: String, values: Map<String, Any?>): Boolean {
        val edit = prefs(name).edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Float -> edit.putFloat(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                else -> error("Unsupported preference")
            }
        }
        return edit.commit()
    }

    @Synchronized
    fun restore(data: Map<String, Map<String, Any>>) = LibraryMaintenance.exclusive { restoreLocked(data) }

    private fun restoreLocked(data: Map<String, Map<String, Any>>) {
        require(data.isNotEmpty() && data.keys.all { it in sections })
        val names = data.keys.filterNot { it == "fuyu_cover_backup" }.toSet() +
            if ("fuyu_cover_backup" in data) setOf("fuyu_overrides") else emptySet()
        val previous = names.filterNot { it == "fuyu_source_profiles" }.associateWith { prefs(it).all }
        val previousSources = if ("fuyu_source_profiles" in data) sources().exportState() else null
        val oldCovers = overrides.entries.value.values.mapNotNull { it.coverFile }.toSet()
        var staged: Map<String, String> = emptyMap()
        var committed = false
        try {
            data["fuyu_cover_backup"]?.let { staged = overrides.stageCovers(it.getValue("entries") as String) }
            data.filterKeys { it != "fuyu_cover_backup" && it != "fuyu_source_profiles" }.forEach { (name, values) ->
                val merged = if (name == "fuyu_bookmarks") mapOf("entries" to MangaBookmarks.serialize(
                    mergeBookmarks(bookmarks.entries.value, MangaBookmarks.parse(values.getValue("entries") as String))
                )) else values
                check(write(name, merged)) { "Could not save backup" }
            }
            if (staged.isNotEmpty()) check(write("fuyu_overrides", mapOf("entries" to overrides.metadataWithCovers(staged))))
            data["fuyu_source_profiles"]?.let { sources().restoreState(JSONObject(it.getValue("state") as String)) }
            committed = true
        } catch (e: Exception) {
            previous.forEach { (name, values) -> runCatching { write(name, values) } }
            if (previousSources != null) runCatching { sources().restoreState(previousSources) }
            throw e
        } finally {
            shelf.reload(); categories.reload(); bookmarks.reload(); updates.reload(); overrides.reload(); stats.reload(); onRestored()
            if (committed) oldCovers.forEach(overrides::deleteUnused)
            else overrides.discardStagedCovers(staged.values)
        }
    }
}
