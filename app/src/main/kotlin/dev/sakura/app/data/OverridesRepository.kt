package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** Пользовательские правки романа (экран «Изменить»). null в поле — значит «как на сайте». */
data class NovelOverride(
    val title: String? = null,
    val coverFile: String? = null,
    val author: String? = null,
    val summary: String? = null,
    /** Имя значения NovelStatus. */
    val status: String? = null,
    val genres: List<String>? = null,
) {
    val isEmpty: Boolean get() = title == null && coverFile == null && author == null && summary == null && status == null && genres == null
}

/**
 * Переопределения хранятся отдельно от данных сайта: обновление романа их не затирает.
 * Обложки копируются в filesDir/covers, чтобы переживать удаление исходного файла.
 */
class OverridesRepository(private val context: Context) {
    private val file = RepositorySnapshot(File(context.filesDir, "overrides.json"))
    private val coversDir = File(context.filesDir, "covers")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(load())
    private val pendingDeletes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val state: StateFlow<Map<String, NovelOverride>> = _state.asStateFlow()
    private val writer = ConflatedSnapshotWriter(scope, { _state.value }) { snapshot ->
        file.write(toJson(snapshot).toString())
        pendingDeletes.toList().forEach { old ->
            if (snapshot.values.none { it.coverFile == old } && _state.value.values.none { it.coverFile == old }) {
                deleteFile(old)
                pendingDeletes.remove(old)
            }
        }
    }
    internal suspend fun flush() = writer.flush()

    fun get(pluginId: String, path: String): NovelOverride? = _state.value[libraryKey(pluginId, path)]

    /** Пустое переопределение удаляется. Заменённый или убранный файл обложки удаляется с диска. */
    fun set(pluginId: String, path: String, replacement: NovelOverride) {
        val value = replacement.copy(coverFile = replacement.coverFile?.let { checkNotNull(OwnedResources.file(context, "covers", it)).absolutePath })
        val k = libraryKey(pluginId, path)
        val old = _state.value[k]?.coverFile
        require(value.coverFile == null || OwnedResources.file(context, "covers", value.coverFile)?.isFile == true) { "Invalid cover file" }
        if (old != null && old != value.coverFile) pendingDeletes.add(old)
        _state.updateRepository { m -> if (value.isEmpty) m - k else m + (k to value) }
        writer.request()
    }

    /** Копирует выбранную картинку в хранилище приложения. Возвращает путь к копии или null, если не удалось. */
    suspend fun importCover(uri: Uri): String? = try {
        importResource(context, uri, "covers", 20L * 1024 * 1024) { file ->
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, options)
            options.outWidth > 0 && options.outHeight > 0 && options.outWidth.toLong() * options.outHeight <= 64_000_000L
        }.canonicalPath
    } catch (error: kotlinx.coroutines.CancellationException) { throw error }
    catch (error: Exception) {
        dev.sakura.plugin.AppLog.w("storage", "Cannot import cover", error)
        null
    }

    internal fun forgetLocalNovel(pluginId: String, path: String) {
        val key = libraryKey(pluginId, path)
        val old = _state.value[key]?.coverFile
        if (old != null) pendingDeletes.add(old)
        _state.updateRepository { it - key }
        writer.request()
    }

    fun deleteFile(path: String) {
        val target = OwnedResources.file(context, "covers", path) ?: throw IOException("Invalid cover file")
        if (target.exists() && !target.delete()) throw IOException("Cannot remove imported cover")
    }

    private fun load(): Map<String, NovelOverride> {
        return file.read(emptyMap()) { text ->
            val o = JSONObject(text)
            o.keys().asSequence().associateWith { k ->
                val v = o.getJSONObject(k)
                NovelOverride(
                    title = if (v.isNull("t")) null else v.optString("t").ifEmpty { null },
                    coverFile = if (v.isNull("c")) null else OwnedResources.file(context, "covers", v.getString("c"))?.absolutePath,
                    author = if (v.isNull("a")) null else v.optString("a").ifEmpty { null },
                    summary = if (v.isNull("s")) null else v.optString("s").ifEmpty { null },
                    status = if (v.isNull("st")) null else v.optString("st").ifEmpty { null },
                    genres = v.optJSONArray("g")?.let { a -> (0 until a.length()).map { a.getString(it) } },
                )
            }
        }
    }

    private fun toJson(m: Map<String, NovelOverride>): JSONObject = JSONObject().also { o ->
        m.forEach { (k, v) ->
            o.put(
                k,
                JSONObject()
                    .put("t", v.title ?: JSONObject.NULL).put("c", v.coverFile?.let { OwnedResources.file(context, "covers", it)?.let { file -> "covers/${file.name}" } } ?: JSONObject.NULL)
                    .put("a", v.author ?: JSONObject.NULL).put("s", v.summary ?: JSONObject.NULL)
                    .put("st", v.status ?: JSONObject.NULL)
                    .put("g", v.genres?.let { org.json.JSONArray(it) } ?: JSONObject.NULL),
            )
        }
    }

}
