// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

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
    private val prefs = app.roomPreferences("fuyu_overrides")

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

    fun exportCovers(): JSONObject = JSONObject().apply {
        var total = 0L
        _entries.value.forEach { (key, value) ->
            val file = value.coverFile?.let { File(directory, it) } ?: return@forEach
            if (file.isFile) {
                val size = file.length()
                require(size in 1..(20L * 1024 * 1024))
                total += size
                require(total <= 40L * 1024 * 1024) { "Cover backup is too large" }
                put(key, android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
            }
        }
    }

    /** Stage new files without altering existing covers. */
    fun stageCovers(raw: String): Map<String, String> {
        val json = JSONObject(raw)
        val staged = mutableMapOf<String, String>()
        try {
            check(directory.exists() || directory.mkdirs())
            var total = 0L
            for (key in json.keys()) {
                require(key.matches(Regex("[0-9a-f]{64}")))
                val encoded = json.getString(key)
                require(encoded.length <= 28_000_000)
                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                total += bytes.size
                require(bytes.size in 1..(20 * 1024 * 1024) && total <= 40L * 1024 * 1024)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0)
                val name = UUID.randomUUID().toString() + ".img"
                File(directory, name).writeBytes(bytes)
                staged[key] = name
            }
            return staged
        } catch (e: Exception) {
            staged.values.forEach { File(directory, it).delete() }
            throw e
        }
    }

    fun metadataWithCovers(files: Map<String, String>): String = JSONObject().apply {
        val current = load().toMutableMap()
        files.forEach { (key, file) -> current[key] = (current[key] ?: MangaOverride()).copy(coverFile = file) }
        current.forEach { (key, value) -> if (!value.empty) put(key, value.json()) }
    }.toString()

    fun discardStagedCovers(files: Collection<String>) { files.forEach { File(directory, it).delete() } }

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

    suspend fun importCover(bitmap: android.graphics.Bitmap): String = withContext(Dispatchers.IO) {
        check(directory.exists() || directory.mkdirs())
        val name = UUID.randomUUID().toString() + ".img"
        val file = File(directory, name)
        try {
            file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            require(file.length() in 1..(20L * 1024 * 1024)) { "Cover is too large" }
            name
        } catch (e: Exception) { file.delete(); throw e }
    }

    @Synchronized fun deleteUnused(name: String) {
        if (name.matches(Regex("[0-9a-f-]{36}\\.img")) && _entries.value.values.none { it.coverFile == name })
            File(directory, name).delete()
    }
}
