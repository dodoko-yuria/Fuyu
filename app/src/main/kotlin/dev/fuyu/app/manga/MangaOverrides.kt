// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import java.io.File
import java.util.UUID

/** User changes are stored separately from source metadata. Null fields follow the source. */
internal data class MangaOverride(
    val title: String? = null,
    val authors: List<String>? = null,
    val description: String? = null,
    val state: String? = null,
    val tags: List<String>? = null,
    val coverFile: String? = null,
) {
    val empty: Boolean get() = title == null && authors == null && description == null &&
        state == null && tags == null && coverFile == null

    fun json() = JSONObject().apply {
        title?.let { put("title", it) }
        authors?.let { put("authors", JSONArray(it)) }
        description?.let { put("description", it) }
        state?.let { put("state", it) }
        tags?.let { put("tags", JSONArray(it)) }
        coverFile?.let { put("coverFile", it) }
    }

    companion object {
        fun from(json: JSONObject): MangaOverride {
            fun strings(key: String) = json.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }
            return MangaOverride(
                json.optString("title").takeIf { it.isNotBlank() }, strings("authors"),
                json.optString("description").takeIf { it.isNotBlank() },
                json.optString("state").takeIf { name -> name == "UNKNOWN" || MangaState.entries.any { it.name == name } },
                strings("tags"), json.optString("coverFile").takeIf { it.matches(Regex("[0-9a-f-]{36}\\.img")) },
            )
        }
    }
}

internal class MangaOverrides(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.filesDir, "fuyu_covers")
    private val prefs = app.getSharedPreferences("fuyu_overrides", Context.MODE_PRIVATE)

    private fun load(): Map<String, MangaOverride> = runCatching {
        val json = JSONObject(prefs.getString("entries", "{}") ?: "{}")
        json.keys().asSequence().filter { it.matches(Regex("[0-9a-f]{64}")) }.mapNotNull { key ->
            runCatching { key to MangaOverride.from(json.getJSONObject(key)) }.getOrNull()
        }.toMap()
    }.getOrDefault(emptyMap())

    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()

    fun reload() { _entries.value = load() }

    /** Covers stay on the device. Text edits can be restored on another device. */
    fun exportMetadata(): JSONObject = JSONObject().apply {
        _entries.value.forEach { (key, value) ->
            val text = value.copy(coverFile = null)
            if (!text.empty) put(key, text.json())
        }
    }

    fun prepareRestore(json: JSONObject): String = JSONObject().apply {
        json.keys().forEach { key ->
            require(key.matches(Regex("[0-9a-f]{64}")))
            val value = MangaOverride.from(json.getJSONObject(key)).copy(coverFile = _entries.value[key]?.coverFile)
            if (!value.empty) put(key, value.json())
        }
        _entries.value.forEach { (key, value) ->
            if (!has(key) && value.coverFile != null) put(key, MangaOverride(coverFile = value.coverFile).json())
        }
    }.toString()

    fun display(manga: Manga, values: Map<String, MangaOverride> = _entries.value): Manga {
        val value = values[mangaKey(manga.source.name, manga.id)] ?: return manga
        val cover = value.coverFile?.let { File(directory, it).takeIf(File::isFile)?.absolutePath }
        return manga.copy(
            title = value.title ?: manga.title,
            authors = value.authors?.toSet() ?: manga.authors,
            description = value.description ?: manga.description,
            state = if (value.state == null) manga.state else MangaState.entries.find { it.name == value.state },
            tags = value.tags?.map { MangaTag(it, mangaKey(it), manga.source) }?.toSet() ?: manga.tags,
            coverUrl = cover ?: manga.coverUrl,
            largeCoverUrl = cover ?: manga.largeCoverUrl,
        )
    }

    fun display(entry: ShelfEntry, values: Map<String, MangaOverride>): ShelfEntry {
        val value = values[entry.key] ?: return entry
        val cover = value.coverFile?.let { File(directory, it).takeIf(File::isFile)?.absolutePath }
        return entry.copy(title = value.title ?: entry.title, authors = value.authors?.toSet() ?: entry.authors,
            cover = cover ?: entry.cover, largeCover = cover ?: entry.largeCover)
    }

    @Synchronized fun save(key: String, value: MangaOverride) {
        require(key.matches(Regex("[0-9a-f]{64}")))
        val old = _entries.value[key]?.coverFile
        val next = if (value.empty) _entries.value - key else _entries.value + (key to value)
        val json = JSONObject().apply { next.forEach { (id, item) -> put(id, item.json()) } }
        check(prefs.edit().putString("entries", json.toString()).commit()) { "Could not save changes" }
        _entries.value = next
        if (old != null && next.values.none { it.coverFile == old }) deleteUnused(old)
    }

    suspend fun importCover(uri: Uri): String = withContext(Dispatchers.IO) {
        check(directory.exists() || directory.mkdirs())
        val name = UUID.randomUUID().toString() + ".img"
        val file = File(directory, name)
        try {
            val stream = app.contentResolver.openInputStream(uri) ?: error("Cannot open image")
            stream.use { input -> file.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 20L * 1024 * 1024) { "Image is too large" }
                    output.write(buffer, 0, count)
                }
            } }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            require(options.outWidth > 0 && options.outHeight > 0) { "Invalid image" }
            name
        } catch (e: Exception) { file.delete(); throw e }
    }

    @Synchronized fun deleteUnused(name: String) {
        if (name.matches(Regex("[0-9a-f-]{36}\\.img")) && _entries.value.values.none { it.coverFile == name })
            File(directory, name).delete()
    }
}
