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

/** Запись истории: роман + глава, на которой остановились. Создаётся, как только открыта любая глава. */
data class HistoryItem(
    val pluginId: String,
    val path: String,
    val name: String,
    val cover: String?,
    val imageHeaders: Map<String, String>,
    /** Всего глав на момент открытия — для процента прочитанного. */
    val chapterCount: Int,
    val chapterPath: String,
    val chapterName: String,
    val time: Long,
)

/** История чтения (filesDir/history.json). Свежие записи первыми, один роман — одна запись. */
class HistoryRepository(context: Context, private val stats: ReadingStats? = null) {
    private val file = RepositorySnapshot(File(context.filesDir, "history.json"))
    private val imageHeaders = ImageHeaderVault(context, "history")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<List<HistoryItem>> = _state.asStateFlow()
    private val writer = ConflatedSnapshotWriter(scope, { _state.value }) { snapshot ->
        val headers = snapshot.associate { libraryKey(it.pluginId, it.path) to it.imageHeaders }
        imageHeaders.save(headers)
        file.write(toJson(snapshot).toString())
        imageHeaders.metadataCommitted(headers)
    }


    internal suspend fun flush() = writer.flush()
    fun record(item: HistoryItem) = change { list ->
        (listOf(item) + list.filterNot { it.pluginId == item.pluginId && it.path == item.path }).take(MAX)
    }

    internal fun updateLocalCount(path: String, count: Int) = change { list ->
        list.map { item ->
            if (item.pluginId == dev.sakura.plugin.LocalNovelSource.ID && item.path == path) item.copy(chapterCount = count) else item
        }
    }

    /** Keep the historical visit and its timestamp; removed chapters restart at the new first chapter. */
    internal fun reviseLocal(path: String, novel: dev.sakura.plugin.NovelDetails, matches: Map<String, String>) {
        val active = novel.chapters.associateBy { it.path }
        change { list ->
            list.map { item ->
                if (item.pluginId != dev.sakura.plugin.LocalNovelSource.ID || item.path != path) item
                else {
                    val chapter = active[matches[item.chapterPath] ?: item.chapterPath] ?: novel.chapters.first()
                    item.copy(name = novel.name, cover = novel.cover, chapterCount = novel.chapters.size,
                        chapterPath = chapter.path, chapterName = chapter.name)
                }
            }
        }
    }

    fun remove(pluginId: String, path: String) = removeAll(setOf(libraryKey(pluginId, path)))

    /** Удаляет только выбранные записи истории и их статистику, независимо от библиотеки. */
    fun removeAll(keys: Set<String>) {
        synchronized(RepositorySnapshot.monitor) {
            val removed = _state.value.map { libraryKey(it.pluginId, it.path) }.filter { it in keys }.toSet()
            if (removed.isNotEmpty()) {
                change { list -> list.filterNot { libraryKey(it.pluginId, it.path) in removed } }
                stats?.forgetNovels(removed)
            }
        }
    }

    private fun change(f: (List<HistoryItem>) -> List<HistoryItem>) {
        _state.updateRepository(f)
        writer.request()
    }

    private fun load(): List<HistoryItem> {
        return file.read(emptyList()) { text ->
            val a = JSONArray(text)
            (0 until a.length()).mapNotNull { idx ->
                runCatching {
                    val o = a.getJSONObject(idx)
                    val h = o.optJSONObject("h")
                    HistoryItem(
                        pluginId = o.getString("pid"), path = o.getString("path"), name = o.optString("name"),
                        cover = if (o.isNull("cover")) null else o.optString("cover").ifEmpty { null },
                        imageHeaders = imageHeaders.restore(libraryKey(o.getString("pid"), o.getString("path")), h?.keys()?.asSequence()?.associateWith { k -> h.optString(k) }.orEmpty()),
                        chapterCount = o.optInt("count"), chapterPath = o.optString("cp"),
                        chapterName = o.optString("cn"), time = o.optLong("t"),
                    )
                }.getOrNull()
            }.sortedByDescending { it.time }
        }
    }

    private fun toJson(list: List<HistoryItem>): JSONArray = JSONArray().also { a ->
        list.forEach { i ->
            a.put(
                JSONObject().put("pid", i.pluginId).put("path", i.path).put("name", i.name)
                    .put("cover", i.cover ?: JSONObject.NULL)
                    .put("h", JSONObject(ImageHeaderVault.publicHeaders(i.imageHeaders)))
                    .put("count", i.chapterCount).put("cp", i.chapterPath).put("cn", i.chapterName).put("t", i.time)
            )
        }
    }


    private companion object {
        const val MAX = 300
    }
}
