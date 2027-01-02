// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Room-backed SharedPreferences compatibility for the app's existing typed settings and records.
 * Reads stay synchronous from a process-local snapshot; Room writes are serialized off the UI thread.
 */
internal object AppPreferences {
    private const val META_SCOPE = "__fuyu_migrations"
    private const val LEGACY_MIGRATION = "shared_preferences_v1"
    private const val LEGACY_CLEANUP = "shared_preferences_cleanup_v1"
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor()
    private val files = mutableMapOf<String, RoomPreferenceFile>()
    @Volatile private var initialized = false
    private lateinit var database: FuyuDatabase
    private lateinit var privateDatabase: FuyuDatabase
    @Volatile private var initialValues: Map<String, Map<String, Any>> = emptyMap()
    private val privateNames = setOf("fuyu_cookie_paths", "fuyu_parser_preferences", "fuyu_source_sessions")

    private val legacyNames = setOf(
        "fuyu_auto_download_seen",
        "fuyu_bookmarks",
        "fuyu_catalog_preferences",
        "fuyu_cookie_paths",
        "fuyu_crash",
        "fuyu_diagnostics",
        "fuyu_download_format",
        "fuyu_download_history",
        "fuyu_downloads",
        "fuyu_external_storage",
        "fuyu_library_categories",
        "fuyu_library_view",
        "fuyu_manga_positions",
        "fuyu_network",
        "fuyu_new_sources",
        "fuyu_onboarding",
        "fuyu_opds",
        "fuyu_overrides",
        "fuyu_page_exports",
        "fuyu_parser_preferences",
        "fuyu_periodic_backup",
        "fuyu_public_source_scores",
        "fuyu_reader_preferences",
        "fuyu_reading_stats",
        "fuyu_recommendation_notices",
        "fuyu_recommendation_preferences",
        "fuyu_search",
        "fuyu_shelf",
        "fuyu_source_health",
        "fuyu_source_sessions",
        "fuyu_sources",
        "fuyu_stale_tracks",
        "fuyu_theme",
        "fuyu_title_preferences",
        "fuyu_title_queries",
        "fuyu_ui_language",
        "fuyu_updates",
        "fuyu_widgets",
        "reader_hidden_images",
        "reader_pace",
    )

    /** Must run before app components first read persistent settings. Safe to call more than once. */
    fun initialize(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val app = context.applicationContext
            val db = FuyuDatabase.get(app)
            val privateDb = FuyuDatabase.get(app, "fuyu-private.db")
            val loaded = runBlocking(Dispatchers.IO) {
                suspend fun migrate(database: FuyuDatabase, names: Set<String>) {
                    val dao = database.preferences()
                    database.withTransaction {
                        if (dao.value(META_SCOPE, LEGACY_MIGRATION) == null) {
                            val old = names.flatMap { scope ->
                                app.getSharedPreferences(scope, Context.MODE_PRIVATE).all.mapNotNull { (key, value) ->
                                    value?.toRow(scope, key)
                                }
                            }
                            dao.put(old + PreferenceRow(META_SCOPE, LEGACY_MIGRATION, "boolean", "true"))
                        }
                    }
                }
                migrate(db, legacyNames - privateNames)
                migrate(privateDb, legacyNames.intersect(privateNames))
                // Remove old XML only after the Room transaction (including its marker) succeeds.
                if (db.preferences().value(META_SCOPE, LEGACY_CLEANUP) == null) {
                    for (name in legacyNames) {
                        check(app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()) {
                            "Could not retire legacy preferences: $name"
                        }
                    }
                    db.preferences().put(listOf(PreferenceRow(META_SCOPE, LEGACY_CLEANUP, "boolean", "true")))
                }
                (db.preferences().all() + privateDb.preferences().all()).asSequence()
                    .groupBy({ it.scope }, { it.key to it.toValue() })
                    .mapValues { (_, entries) -> entries.toMap() }
            }
            initialValues = loaded
            database = db
            privateDatabase = privateDb
            initialized = true
        }
    }

    fun get(context: Context, name: String): SharedPreferences {
        initialize(context)
        val scope = scopedName(context, name)
        synchronized(lock) {
            return files.getOrPut(scope) {
                val db = if (name in privateNames) privateDatabase else database
                RoomPreferenceFile(
                    name = scope,
                    initial = initialValues[scope].orEmpty(),
                    database = db,
                    writer = writer,
                )
            }
        }
    }

    fun database(context: Context): FuyuDatabase {
        initialize(context)
        return database
    }

    fun enqueueDatabaseWrite(write: suspend () -> Unit) {
        writer.execute {
            runCatching { runBlocking(Dispatchers.IO) { write() } }
        }
    }

    fun commitDatabaseWrite(write: suspend () -> Unit): Boolean = try {
        writer.submit { runBlocking(Dispatchers.IO) { write() } }.get()
        true
    } catch (_: Exception) {
        false
    }

    fun awaitWrites(): Boolean = try {
        writer.submit {}.get()
        true
    } catch (_: Exception) {
        false
    }

    fun preferenceScope(context: Context, name: String = ""): String = scopedName(context, name)

    fun clearScopedDataForTests(context: Context) {
        val prefix = preferenceScope(context)
        require(prefix.isNotEmpty()) { "Refusing to clear unscoped application data" }
        check(commitDatabaseWrite {
            database.preferences().deleteScopePrefix(prefix)
            privateDatabase.preferences().deleteScopePrefix(prefix)
            database.library().deleteAll(prefix)
            database.categories().deleteAll(prefix)
            database.bookmarks().deleteAll(prefix)
            database.readingStats().deleteStats(prefix)
            database.readingStats().deleteCompletions(prefix)
            database.readingPositions().deleteAll(prefix)
            database.mangaDownloads().deleteAll(prefix)
            database.downloadHistory().deleteAll(prefix)
            database.mangaUpdates().deleteAll(prefix)
            database.diagnosticLogs().deleteAll(prefix)
            database.crashReports().deleteAll(prefix)
        }) { "Could not clear scoped test data" }
    }

    private fun persist(
        database: FuyuDatabase,
        scope: String,
        clear: Boolean,
        changes: Map<String, Any?>,
    ) {
        runBlocking(Dispatchers.IO) {
            database.withTransaction {
                val dao = database.preferences()
                if (clear) dao.deleteScope(scope)
                val removals = changes.filterValues { it == null }.keys.toList()
                if (removals.isNotEmpty()) dao.deleteKeys(scope, removals)
                val updates = changes.mapNotNull { (key, value) -> value?.toRow(scope, key) }
                if (updates.isNotEmpty()) dao.put(updates)
            }
        }
    }

    private fun Any.toRow(scope: String, key: String): PreferenceRow = when (this) {
        is String -> PreferenceRow(scope, key, "string", this)
        is Boolean -> PreferenceRow(scope, key, "boolean", toString())
        is Int -> PreferenceRow(scope, key, "int", toString())
        is Long -> PreferenceRow(scope, key, "long", toString())
        is Float -> PreferenceRow(scope, key, "float", toString())
        is Set<*> -> {
            require(all { it is String }) { "Unsupported preference set: $scope/$key" }
            PreferenceRow(scope, key, "string_set", org.json.JSONArray(map { it as String }).toString())
        }
        else -> error("Unsupported preference value: $scope/$key")
    }

    private fun PreferenceRow.toValue(): Any = when (valueType) {
        "string" -> value
        "boolean" -> value.toBooleanStrict()
        "int" -> value.toInt()
        "long" -> value.toLong()
        "float" -> value.toFloat()
        "string_set" -> org.json.JSONArray(value).let { array ->
            (0 until array.length()).mapTo(linkedSetOf()) { array.getString(it) }
        }
        else -> error("Unsupported preference type: $valueType")
    }

    private fun scopedName(context: Context, name: String): String {
        var current: Context? = context
        while (current != null) {
            if (current is ScopedRoomPreferencesContext) return current.roomPreferencePrefix + name
            current = (current as? ContextWrapper)?.baseContext
        }
        return name
    }

    private class RoomPreferenceFile(
        private val name: String,
        initial: Map<String, Any>,
        private val database: FuyuDatabase,
        private val writer: java.util.concurrent.ExecutorService,
    ) : SharedPreferences {
        private val values = initial.toMutableMap()
        private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): Map<String, *> = synchronized(values) {
            values.mapValues { (_, value) -> value.copyValue() }
        }

        override fun getString(key: String, defValue: String?): String? = synchronized(values) {
            values[key]?.let { it as? String ?: wrongType(key, "String") } ?: defValue
        }

        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = synchronized(values) {
            values[key]?.let { (it as? Set<*>)?.mapTo(linkedSetOf()) { item ->
                item as? String ?: wrongType(key, "Set<String>")
            } ?: wrongType(key, "Set<String>") } ?: defValues?.toSet()
        }

        override fun getInt(key: String, defValue: Int): Int = synchronized(values) {
            values[key]?.let { it as? Int ?: wrongType(key, "Int") } ?: defValue
        }

        override fun getLong(key: String, defValue: Long): Long = synchronized(values) {
            values[key]?.let { it as? Long ?: wrongType(key, "Long") } ?: defValue
        }

        override fun getFloat(key: String, defValue: Float): Float = synchronized(values) {
            values[key]?.let { it as? Float ?: wrongType(key, "Float") } ?: defValue
        }

        override fun getBoolean(key: String, defValue: Boolean): Boolean = synchronized(values) {
            values[key]?.let { it as? Boolean ?: wrongType(key, "Boolean") } ?: defValue
        }

        override fun contains(key: String): Boolean = synchronized(values) { key in values }

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
            listeners.add(listener)
        }

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
            listeners.remove(listener)
        }

        private fun applyChanges(clear: Boolean, changes: Map<String, Any?>, wait: Boolean): Boolean {
            val changed = linkedSetOf<String>()
            var pending: Future<*>? = null
            synchronized(values) {
                if (clear) {
                    changed += values.keys
                    values.clear()
                }
                changes.forEach { (key, value) ->
                    val old = values[key]
                    if (value == null) {
                        if (values.remove(key) != null) changed += key
                    } else {
                        val copy = value.copyValue()
                        if (old != copy) {
                            values[key] = copy
                            changed += key
                        }
                    }
                }
                if (changed.isNotEmpty() || clear) {
                    val task = Runnable { AppPreferences.persist(database, name, clear, changes) }
                    pending = if (wait) writer.submit(task) else {
                        writer.execute(task)
                        null
                    }
                }
            }
            changed.forEach { key ->
                listeners.forEach { listener -> runCatching { listener.onSharedPreferenceChanged(this, key) } }
            }
            if (pending == null) return true
            return if (wait) {
                try {
                    pending?.get()
                    true
                } catch (_: Exception) {
                    false
                }
            } else {
                true
            }
        }

        private inner class Editor : SharedPreferences.Editor {
            private val changes = linkedMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String, value: String?): SharedPreferences.Editor = put(key, value)
            override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
                put(key, values?.toSet())
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = put(key, value)
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = put(key, value)
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = put(key, value)
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = put(key, value)
            override fun remove(key: String): SharedPreferences.Editor = put(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clear = true }
            override fun commit(): Boolean = applyChanges(clear, changes.toMap(), wait = true)
            override fun apply() { applyChanges(clear, changes.toMap(), wait = false) }
            private fun put(key: String, value: Any?): SharedPreferences.Editor = apply { changes[key] = value }
        }

        private fun Any.copyValue(): Any = if (this is Set<*>) this.toSet() else this

        private fun wrongType(key: String, expected: String): Nothing =
            throw ClassCastException("Preference '$key' is not a $expected")
    }
}

/** Instrumented tests can isolate persistence without wrapping Android's SharedPreferences. */
internal interface ScopedRoomPreferencesContext {
    val roomPreferencePrefix: String
}

internal fun Context.roomPreferences(name: String): SharedPreferences = AppPreferences.get(this, name)
