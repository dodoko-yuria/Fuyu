package dev.sakura.app.data


import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Роман в библиотеке. Общая для всех источников: ключ — пара (pluginId, path). */
data class LibraryItem(
    val pluginId: String,
    val path: String,
    val name: String,
    val cover: String?,
    /** Заголовки для обложки (imageRequestInit плагина), чтобы она грузилась и вне экрана плагина. */
    val imageHeaders: Map<String, String>,
    /** Сколько глав было при последнем открытии романа — для счётчика непрочитанных. */
    val chapterCount: Int,
    val addedAt: Long,
    val status: dev.sakura.plugin.NovelStatus? = null,
)

/** Последняя открытая глава романа («Продолжить чтение»). */
data class ReadingProgress(val chapterPath: String, val chapterName: String, val time: Long)

data class LibraryState(
    val items: List<LibraryItem> = emptyList(),
    /** libraryKey -> пути прочитанных глав. Хранится и для романов вне библиотеки. */
    val read: Map<String, Set<String>> = emptyMap(),
    val progress: Map<String, ReadingProgress> = emptyMap(),
)

internal data class LibraryContents(val items: List<LibraryItem>, val read: Map<String, Set<String>>)

fun libraryKey(pluginId: String, path: String) = "$pluginId|$path"

/**
 * Библиотека, отметки прочитанного и прогресс в одном JSON-файле (filesDir/library.json).
 * Запись — в фоне, по временному файлу + rename; из UI доступен только StateFlow.
 */
class LibraryRepository(context: Context, private val stats: ReadingStats? = null) {
    private val file = RepositorySnapshot(File(context.filesDir, "library.json"))
    private val imageHeaders = ImageHeaderVault(context, "library")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryState> = _state.asStateFlow()
    internal val contents = state.map { LibraryContents(it.items, it.read) }.distinctUntilChanged()
    private val writer = ConflatedSnapshotWriter(scope, { _state.value }) { snapshot ->
        val headers = snapshot.items.associate { libraryKey(it.pluginId, it.path) to it.imageHeaders }
        imageHeaders.save(headers)
        file.write(toJson(snapshot).toString())
        imageHeaders.metadataCommitted(headers)
    }


    internal suspend fun flush() = writer.flush()
    fun add(item: LibraryItem) = change { s ->
        if (s.items.any { it.pluginId == item.pluginId && it.path == item.path }) s else s.copy(items = s.items + item)
    }

    fun remove(pluginId: String, path: String) { removeWithUndo(pluginId, path) }

    /** Remove membership and statistics together, retaining only this operation's undo data. */
    internal fun removeWithUndo(pluginId: String, path: String): (() -> Unit)? = synchronized(RepositorySnapshot.monitor) {
        val item = _state.value.items.firstOrNull { it.pluginId == pluginId && it.path == path }
            ?: return@synchronized null
        change { s -> s.copy(items = s.items.filterNot { it.pluginId == pluginId && it.path == path }) }
        val removed = stats?.takeNovels(setOf(libraryKey(pluginId, path))).orEmpty()
        val undo: () -> Unit = {
            synchronized(RepositorySnapshot.monitor) {
                add(item)
                stats?.restoreRemoved(removed)
            }
            Unit
        }
        undo
    }

    /** Reconcile chapter state by permanent paths, never by ordinal. */
    internal fun reviseLocal(path: String, novel: dev.sakura.plugin.NovelDetails, matches: Map<String, String>) = change { s ->
        val plugin = dev.sakura.plugin.LocalNovelSource.ID
        val key = libraryKey(plugin, path)
        val active = novel.chapters.associateBy { it.path }
        val read = s.read[key].orEmpty().mapNotNullTo(linkedSetOf()) { previous ->
            (matches[previous] ?: previous).takeIf { it in active }
        }
        val progress = s.progress[key]?.let { previous ->
            active[matches[previous.chapterPath] ?: previous.chapterPath]?.let { chapter ->
                previous.copy(chapterPath = chapter.path, chapterName = chapter.name)
            }
        }
        val items = s.items.map {
            if (it.pluginId == plugin && it.path == path) it.copy(
                name = novel.name, cover = novel.cover, chapterCount = novel.chapters.size,
            ) else it
        }
        s.copy(items = items, read = if (read.isEmpty()) s.read - key else s.read + (key to read),
            progress = if (progress == null) s.progress - key else s.progress + (key to progress))
    }

    internal fun forgetLocal(pluginId: String, path: String) = change { s ->
        val key = libraryKey(pluginId, path)
        s.copy(items = s.items.filterNot { it.pluginId == pluginId && it.path == path }, read = s.read - key, progress = s.progress - key)
    }

    /** Copy only explicitly matched chapters. Keep all old read/progress records even after removing the library entry. */
    fun migrate(
        fromPluginId: String,
        fromPath: String,
        target: LibraryItem,
        matches: Map<String, dev.sakura.plugin.ChapterItem>,
        removeSource: Boolean,
    ) {
        synchronized(RepositorySnapshot.monitor) {
            change { s ->
                val from = libraryKey(fromPluginId, fromPath)
                val to = libraryKey(target.pluginId, target.path)
                require(fromPluginId != target.pluginId && from != to)
                require(s.items.any { libraryKey(it.pluginId, it.path) == from }) { "Original novel is not in library" }
                val sourceRead = s.read[from].orEmpty()
                val sourceProgress = s.progress[from]
                if (removeSource) {
                    require(sourceRead.all { it in matches } && (sourceProgress == null || sourceProgress.chapterPath in matches)) {
                        "Unmatched reading progress"
                    }
                }
                val newRead = s.read[to].orEmpty() + sourceRead.mapNotNull { matches[it]?.path }
                val mappedProgress = sourceProgress?.let { old ->
                    matches[old.chapterPath]?.let { chapter -> ReadingProgress(chapter.path, chapter.name, old.time) }
                }
                val existingProgress = s.progress[to]
                val progress = if (mappedProgress != null && (existingProgress == null || mappedProgress.time > existingProgress.time)) {
                    s.progress + (to to mappedProgress)
                } else s.progress
                val updated = if (s.items.any { libraryKey(it.pluginId, it.path) == to }) s.items else s.items + target
                s.copy(
                    items = if (removeSource) updated.filterNot { libraryKey(it.pluginId, it.path) == from } else updated,
                    read = if (newRead.isEmpty()) s.read else s.read + (to to newRead),
                    progress = progress,
                )
            }
            if (removeSource) stats?.forgetNovel(libraryKey(fromPluginId, fromPath))
        }
    }

    /** Обновляет обложку и число глав у романа, который уже в библиотеке (иначе ничего не делает). */
    fun updateMeta(pluginId: String, path: String, cover: String?, chapterCount: Int, name: String? = null, headers: Map<String, String>? = null, status: dev.sakura.plugin.NovelStatus? = null) = change { s ->
        val items = s.items.map {
            if (it.pluginId == pluginId && it.path == path) it.copy(cover = cover ?: it.cover, chapterCount = chapterCount, name = name?.takeIf { n -> n.isNotBlank() } ?: it.name, imageHeaders = headers ?: it.imageHeaders, status = status?.takeUnless { v -> v == dev.sakura.plugin.NovelStatus.Unknown } ?: it.status) else it
        }
        if (items == s.items) s else s.copy(items = items)
    }

    /** Глава открыта: отмечаем прочитанной и запоминаем как место, где остановились. */
    /** Глава открыта: запоминаем её для «Продолжить», но прочитанной ещё не считаем (это делает [markRead] в конце главы). */
    fun markOpened(pluginId: String, novelPath: String, chapterPath: String, chapterName: String) = change { s ->
        val k = libraryKey(pluginId, novelPath)
        val prev = s.progress[k]
        val name = chapterName.ifEmpty { if (prev?.chapterPath == chapterPath) prev.chapterName else "" }
        s.copy(progress = s.progress + (k to ReadingProgress(chapterPath, name, System.currentTimeMillis())))
    }

    /** Массово отмечает главы прочитанными / непрочитанными (режим выделения на странице романа). */
    fun setRead(pluginId: String, novelPath: String, chapterPaths: Collection<String>, read: Boolean) = change { s ->
        val k = libraryKey(pluginId, novelPath)
        val current = s.read[k].orEmpty()
        val next = if (read) current + chapterPaths else current - chapterPaths.toSet()
        s.copy(read = if (next.isEmpty()) s.read - k else s.read + (k to next))
    }

    /** Return the precise delta for undo; unrelated chapter flags and progress are untouched. */
    internal fun changeReadWithUndo(pluginId: String, novelPath: String, chapterPaths: Collection<String>, read: Boolean): (() -> Unit)? {
        val key = libraryKey(pluginId, novelPath)
        val current = state.value.read[key].orEmpty()
        val changed = chapterPaths.toSet().filter { (it in current) != read }
        if (changed.isEmpty()) return null
        setRead(pluginId, novelPath, changed, read)
        return { setRead(pluginId, novelPath, changed, !read) }
    }

    /** Глава дочитана до конца. */
    fun markRead(pluginId: String, novelPath: String, chapterPath: String, chapterName: String) = change { s ->
        val k = libraryKey(pluginId, novelPath)
        val prev = s.progress[k]
        // Повторный вызов без названия не должен затирать уже известное.
        val name = chapterName.ifEmpty { if (prev?.chapterPath == chapterPath) prev.chapterName else "" }
        s.copy(
            read = s.read + (k to (s.read[k].orEmpty() + chapterPath)),
            progress = s.progress + (k to ReadingProgress(chapterPath, name, System.currentTimeMillis())),
        )
    }

    private fun change(f: (LibraryState) -> LibraryState) {
        _state.updateRepository(f)
        writer.request()
    }

    private fun load(): LibraryState {
        return file.read(LibraryState()) { text ->
            val loaded = fromJson(JSONObject(text))
            loaded.copy(items = loaded.items.map { item ->
                item.copy(imageHeaders = imageHeaders.restore(libraryKey(item.pluginId, item.path), item.imageHeaders))
            })
        }
    }


    private companion object {
        fun JSONObject.strOrNull(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

        fun toJson(s: LibraryState): JSONObject = JSONObject()
            .put("items", JSONArray().also { arr ->
                s.items.forEach { i ->
                    arr.put(
                        JSONObject().put("pluginId", i.pluginId).put("path", i.path).put("name", i.name)
                            .put("cover", i.cover ?: JSONObject.NULL)
                            .put("headers", JSONObject(ImageHeaderVault.publicHeaders(i.imageHeaders)))
                            .put("count", i.chapterCount).put("added", i.addedAt).put("status", i.status?.name ?: JSONObject.NULL)
                    )
                }
            })
            .put("read", JSONObject().also { o -> s.read.forEach { (k, v) -> o.put(k, JSONArray(v.toList())) } })
            .put("progress", JSONObject().also { o ->
                s.progress.forEach { (k, p) ->
                    o.put(k, JSONObject().put("c", p.chapterPath).put("n", p.chapterName).put("t", p.time))
                }
            })

        fun fromJson(o: JSONObject): LibraryState {
            val items = o.optJSONArray("items")?.let { a ->
                (0 until a.length()).mapNotNull { idx ->
                    runCatching {
                        val i = a.getJSONObject(idx)
                        val h = i.optJSONObject("headers")
                        LibraryItem(
                            pluginId = i.getString("pluginId"), path = i.getString("path"), name = i.optString("name"),
                            cover = i.strOrNull("cover"),
                            imageHeaders = h?.keys()?.asSequence()?.associateWith { k -> h.optString(k) }.orEmpty(),
                            chapterCount = i.optInt("count"), addedAt = i.optLong("added"),
                            status = i.optString("status").takeIf { it.isNotBlank() && it != "null" }?.let { dev.sakura.plugin.NovelStatus.parse(it) },
                        )
                    }.getOrNull() // битая запись пропускается, а не обнуляет всю библиотеку
                }
            }.orEmpty()
            val read = o.optJSONObject("read")?.let { r ->
                r.keys().asSequence().associateWith { k ->
                    r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
                }
            }.orEmpty()
            val progress = o.optJSONObject("progress")?.let { p ->
                p.keys().asSequence().mapNotNull { k ->
                    p.optJSONObject(k)?.let { v ->
                        k to ReadingProgress(v.optString("c"), v.optString("n"), v.optLong("t"))
                    }
                }.toMap()
            }.orEmpty()
            return LibraryState(items, read, progress)
        }
    }
}
