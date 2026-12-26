package dev.sakura.app.data


import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.io.File

/** Закладки на главы (filesDir/bookmarks.json). Ключ главы: pluginId|путь романа|путь главы. */
class BookmarkRepository(context: Context) {
    private val file = RepositorySnapshot(File(context.filesDir, "bookmarks.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<Set<String>> = _state.asStateFlow()
    private val writer = ConflatedSnapshotWriter(scope, { _state.value }) { snapshot ->
        file.write(JSONArray(snapshot.toList()).toString())
    }
    internal suspend fun flush() = writer.flush()

    fun add(keys: Collection<String>) = change { it + keys }

    fun remove(keys: Collection<String>) = change { it - keys.toSet() }

    internal fun reviseLocal(path: String, active: Set<String>, matches: Map<String, String>) {
        val prefix = "${dev.sakura.plugin.LocalNovelSource.ID}|$path|"
        change { keys -> keys.mapNotNullTo(linkedSetOf()) { key ->
            if (!key.startsWith(prefix)) key
            else {
                val previous = key.removePrefix(prefix)
                val chapter = matches[previous] ?: previous
                if (chapter in active) prefix + chapter else null
            }
        } }
    }

    private fun change(f: (Set<String>) -> Set<String>) {
        _state.updateRepository(f)
        writer.request()
    }

    private fun load(): Set<String> {
        return file.read(emptySet()) { text ->
            val a = JSONArray(text)
            (0 until a.length()).map { a.getString(it) }.toSet()
        }
    }


    companion object {
        fun key(pluginId: String, novelPath: String, chapterPath: String) = "$pluginId|$novelPath|$chapterPath"
    }
}
