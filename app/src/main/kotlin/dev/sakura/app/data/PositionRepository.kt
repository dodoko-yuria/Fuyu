package dev.sakura.app.data


import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Место остановки в главе: номер блока текста и смещение внутри него. */
data class ReadPosition(val index: Int, val offset: Int)

/**
 * «Где остановился читать» для каждой главы (filesDir/positions.json). Хранится до 300 последних глав.
 * Если глава дочитана до конца или стоит в самом начале, запись удаляется: открытие начнётся сверху.
 */
class PositionRepository(context: Context) {
    private data class Entry(val index: Int, val offset: Int, val time: Long)

    private val file = RepositorySnapshot(File(context.filesDir, "positions.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var map: Map<String, Entry> = load()
    private val writer = ConflatedSnapshotWriter(scope, { map }) { snapshot ->
        file.write(toJson(snapshot).toString())
    }


    internal suspend fun flush() = writer.flush()
    fun get(pluginId: String, novelPath: String, chapterPath: String): ReadPosition? =
        map[key(pluginId, novelPath, chapterPath)]?.let { ReadPosition(it.index, it.offset) }

    fun save(pluginId: String, novelPath: String, chapterPath: String, index: Int, offset: Int, atEnd: Boolean) {
        val k = key(pluginId, novelPath, chapterPath)
        synchronized(RepositorySnapshot.monitor) {
            map = if (atEnd || (index == 0 && offset == 0)) {
                map - k
            } else {
                val m = map + (k to Entry(index, offset, System.currentTimeMillis()))
                if (m.size > MAX) m.entries.sortedByDescending { it.value.time }.take(MAX).associate { it.key to it.value } else m
            }
        }
        writer.request()
    }

    internal fun reviseLocal(path: String, active: Set<String>) {
        val prefix = "${dev.sakura.plugin.LocalNovelSource.ID}|$path|"
        synchronized(RepositorySnapshot.monitor) {
            // Edited chapters receive new IDs; their former offsets must not be copied.
            map = map.filterKeys { !it.startsWith(prefix) || it.removePrefix(prefix).removeSuffix("|web-render") in active }
        }
        writer.request()
    }

    internal fun forgetNovel(pluginId: String, path: String) {
        val prefix = "$pluginId|$path|"
        synchronized(RepositorySnapshot.monitor) { map = map.filterKeys { !it.startsWith(prefix) } }
        writer.request()
    }

    private fun key(pluginId: String, novelPath: String, chapterPath: String) = "$pluginId|$novelPath|$chapterPath"

    private fun load(): Map<String, Entry> {
        return file.read(emptyMap()) { text ->
            val o = JSONObject(text)
            o.keys().asSequence().associateWith { k ->
                val a = o.getJSONArray(k)
                Entry(a.getInt(0), a.getInt(1), a.getLong(2))
            }
        }
    }

    private fun toJson(m: Map<String, Entry>): JSONObject = JSONObject().also { o ->
        m.forEach { (k, e) -> o.put(k, JSONArray().put(e.index).put(e.offset).put(e.time)) }
    }


    private companion object {
        const val MAX = 300
    }
}
