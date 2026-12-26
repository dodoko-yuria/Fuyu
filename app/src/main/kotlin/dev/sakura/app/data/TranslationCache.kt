package dev.sakura.app.data

import android.content.Context
import android.util.AtomicFile
import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Сохранённый перевод главы: абзацы и настройки, с которыми он сделан (по ним понятно, актуален ли он). */
data class StoredTranslation(
    val fingerprint: String, val items: List<String?>, val html: String? = null,
    val validationVersion: Int = 0, val sourceSignature: String? = null, val targetLanguage: String? = null,
    val previous: StoredTranslation? = null,
    val site: String? = null,
) {
    val verified: Boolean get() = validationVersion == 2 && fingerprint.startsWith("sakura-v2|") && sourceSignature != null
    /** Переведены ли все абзацы. Частичный перевод (после «Стоп» или ошибки) дополняется кнопкой «Заново». */
    val complete: Boolean get() = verified && items.isNotEmpty() && items.all { !it.isNullOrBlank() }
}

/**
 * Переводы глав на диске. На одну главу хранится один перевод (последний). Переведённая глава остаётся с телефоном,
 * пока вы её не удалите, а множество переведённых глав видно списку глав (значок перевода).
 */
class TranslationCache(private val context: Context, private val layout: NovelDownloadStorage, private val operations: OperationHistory,
    private val downloads: ChapterDownloads, private val translator: ChapterTranslator? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexFile = AtomicFile(File(context.filesDir, "translations_v2.json"))

    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private val verifiedIndex = AtomicFile(File(context.filesDir, "translations_verified_v1.json"))
    private val reconciled = File(context.noBackupFilesDir, "translations-reconciled")
    private val dirtyIndex = File(context.noBackupFilesDir, "translations-dirty")
    private val savedKeys = loadIndex(indexFile)
    private val savedCompleteKeys = loadIndex(verifiedIndex)
    private val _keys = MutableStateFlow(savedKeys.orEmpty())
    private val _completeKeys = MutableStateFlow(savedCompleteKeys.orEmpty().intersect(_keys.value))
    val completeKeys = _completeKeys.asStateFlow()
    /** Ключи переведённых глав (pluginId|путь романа|путь главы, как у закладок и загрузок). */
    val keys: StateFlow<Set<String>> = _keys.asStateFlow()
    private val recovery = scope.launch {
        if (savedKeys == null || savedCompleteKeys == null || dirtyIndex.isFile || !reconciled.isFile) {
            try {
                layout.recoverRegistries()
                reconcileIndex()
            } catch (e: Exception) {
                AppLog.w("translate", "Cannot reconcile translation indexes", e)
            }
        }
    }

    suspend fun repairIndex() = withContext(Dispatchers.IO) {
        recovery.join()
        layout.recoverRegistries()
        reconcileIndex()
    }

    private fun reconcileIndex() {
        layout.access { storage ->
            val candidates = layout.registeredChapterKeys() + _keys.value
            val found = linkedSetOf<String>()
            val completed = linkedSetOf<String>()
            val existing = storage.inventory().keys
            for (key in candidates) {
                val name = runCatching { file(key) }.getOrNull() ?: continue
                if (name !in existing) continue
                val translation = runCatching { decode(readChapter(storage, name)) }.getOrNull() ?: continue
                found.add(key)
                if (translation.complete) completed.add(key)
            }
            saveIndex(found)
            saveCompleteIndex(completed, force = true)
            reconciled.createNewFile()
            dirtyIndex.delete()
        }
    }

    private fun file(key: String) = layout.path(key) + "/_translated/" + (layout.chapterStem(key) + ".chapter.json")

    internal suspend fun saveIllustrations(
        key: String, urls: List<String>, site: String, headers: Map<String, String>, localFiles: Map<String, String> = emptyMap(),
    ): Int = try {
        downloads.saveTranslationImages(key, urls, site, headers, localFiles) { key in _keys.value }
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) {
        AppLog.w("translate", "Cannot save illustrations: ${e.javaClass.simpleName}")
        urls.distinct().size
    }

    suspend fun get(chapterKey: String): StoredTranslation? = withContext(Dispatchers.IO) {
        runCatching {
            val o = layout.access { st -> readChapter(st, file(chapterKey)) }
            decode(o).copy(previous = o.optJSONObject("previous")?.let { runCatching { decode(it) }.getOrNull() })
        }.getOrNull()
    }

    private fun readChapter(st: DownloadStorage, path: String): JSONObject =
        JSONObject(st.input(path).bufferedReader().use { it.readText() })

    private fun decode(o: JSONObject): StoredTranslation {
        val items = o.getJSONArray("i")
        return StoredTranslation(
            o.getString("f"),
            List(items.length()) { if (items.isNull(it)) null else items.getString(it) },
            o.optString("h").ifEmpty { null },
            o.optInt("v", 0), o.optString("source").ifEmpty { null }, o.optString("target").ifEmpty { null },
            site = o.optString("site").ifEmpty { null },
        )
    }

    internal suspend fun checkpoint(
        key: String, fingerprint: String, items: List<String?>, html: String?, sources: List<String>, target: String, site: String = "",
    ) {
        try {
            put(key, fingerprint, items, html, sources, target, site)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("translate", "Cannot save translation checkpoint")
        }
    }

    /**
     * Сохраняет перевод главы. Вместе с ним хранится и текст оригинала (html): так переведённая глава открывается без сети,
     * даже если сам оригинал не скачан.
     */
    internal suspend fun put(chapterKey: String, fingerprint: String, items: List<String?>, html: String?,
        sources: List<String>, target: String, site: String = "") = withContext(Dispatchers.IO) {
        require(fingerprint.startsWith("sakura-v2|") && items.size == sources.size)
        val checked = items.mapIndexed { i, value ->
            value?.takeIf { TranslationIntegrity.check(sources[i], it, target).status == SegmentStatus.VALID }
        }
        val complete = checked.isNotEmpty() && checked.all { !it.isNullOrBlank() }
        try {
            layout.mutate {
            layout.ensureChapterName(chapterKey)
            layout.access { st ->
                val owner = chapterKey.split('|', limit = 3).take(2).joinToString("|")
                check(!LocalBookDeletion.blocked(owner)) { "Local book deletion active" }
                if (chapterKey.startsWith(dev.sakura.plugin.LocalNovelSource.ID + "|")) {
                    check(File(dev.sakura.plugin.LocalNovelSource.root(context), chapterKey.split('|', limit = 3)[1]).isDirectory) { "Local book no longer exists" }
                }
                val name = file(chapterKey)
                val previous = runCatching { readChapter(st, name) }.getOrNull()
                val arr = JSONArray().also { a -> checked.forEach { a.put(it ?: JSONObject.NULL) } }
                val o = JSONObject().put("key", chapterKey).put("v", 2).put("source", translationSourceSignature(sources)).put("target", target).put("f", fingerprint).put("i", arr)
                if (html != null) o.put("h", html)
                site.ifBlank { previous?.optString("site").orEmpty() }.takeIf { it.isNotBlank() }?.let { o.put("site", it) }
                // Keep one previous snapshot in the chapter file until a fully validated replacement is available.
                if (!complete && previous != null) {
                    val oldItems = previous.optJSONArray("i")
                    val oldComplete = oldItems != null && oldItems.length() > 0 &&
                        (0 until oldItems.length()).all { !oldItems.isNull(it) && oldItems.optString(it).isNotBlank() }
                    val archived = previous.optJSONObject("previous") ?: if (previous.optInt("v") != 2 || oldComplete)
                        JSONObject(previous.toString()).also { it.remove("previous") } else null
                    if (archived != null) o.put("previous", archived)
                }
                val bytes = o.toString().toByteArray(Charsets.UTF_8)
                val indexChanged = chapterKey !in _keys.value || complete != (chapterKey in _completeKeys.value)
                val wasDirty = dirtyIndex.isFile
                if (indexChanged && !wasDirty) markIndexDirty()
                st.replace(name) { it.write(bytes) }
                AppLog.d("translate", "cache validation=${checked.count { it != null }}/${sources.size}; bytes=${bytes.size}")
                layout.noteSize(name, bytes.size.toLong())
                if (chapterKey in _keys.value) {
                    // Existing file was replaced; notify size readers without rewriting the unchanged key index.
                    _revision.value += 1
                } else saveIndex(_keys.value + chapterKey)
                saveCompleteIndex(if (complete) _completeKeys.value + chapterKey else _completeKeys.value - chapterKey)
                if (indexChanged && !wasDirty) dirtyIndex.delete()
            }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { AppLog.e("translate", "Cannot save translation", e); throw e }
        if (complete) operations.record(chapterKey, true)
        Unit
    }

    fun remove(chapterKeys: Collection<String>) {
        val keys = chapterKeys.toSet()
        scope.launch {
            try { delete(keys) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { AppLog.e("translate", "Cannot delete translation", e) }
        }
    }

    suspend fun delete(chapterKeys: Collection<String>): RemovalResult = withContext(Dispatchers.IO) {
        recovery.join()
        val keys = chapterKeys.toSet().intersect(_keys.value)
        if (keys.isEmpty()) return@withContext RemovalResult()
        translator?.clearSegmentCache()
        try {
            removeNow(keys, strict = true)
            RemovalResult(keys.size)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            AppLog.e("translate", "Cannot delete translations", error)
            val remaining = try {
                reconcileIndex()
                keys.intersect(_keys.value).size
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { keys.size }
            RemovalResult(keys.size - remaining, remaining, cleanupFailed = remaining == 0)
        }
    }

    private suspend fun removeNow(chapterKeys: Collection<String>, strict: Boolean = false, collectImages: Boolean = true) {
        try {
            downloads.mutateTranslationFiles(collectImages = collectImages) { st ->
                val removed = chapterKeys.filter { it in _keys.value }
                if (removed.isNotEmpty()) {
                    val wasDirty = dirtyIndex.isFile
                    if (!wasDirty) markIndexDirty()
                    for (key in removed) {
                        st.delete(file(key))
                        layout.noteSize(file(key), null)
                        val manifest = downloads.translationManifestName(key)
                        st.delete(manifest)
                        layout.noteSize(manifest, null)
                    }
                    saveIndex(_keys.value - removed.toSet())
                    saveCompleteIndex(_completeKeys.value - removed.toSet())
                    if (!wasDirty) dirtyIndex.delete()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { AppLog.e("translate", "Cannot delete translation", e); if (strict) throw e }
    }

    internal suspend fun removeLocalRevisionChapters(keys: Set<String>) {
        if (keys.isEmpty()) return
        recovery.join()
        reconcileIndex()
        translator?.clearSegmentCache()
        removeNow(keys, strict = true)
    }

    internal suspend fun removeNovelNow(pluginId: String, path: String) {
        recovery.join()
        reconcileIndex()
        translator?.clearSegmentCache()
        removeNow(_keys.value.filter { it.startsWith("$pluginId|$path|") }, strict = true, collectImages = false)
    }

    fun removeNovel(pluginId: String, novelPath: String) {
        val prefix = "$pluginId|$novelPath|"
        remove(_keys.value.filter { it.startsWith(prefix) })
    }

    suspend fun clear(): RemovalResult { recovery.join(); translator?.clearSegmentCache(); return delete(_keys.value) }

    fun sizeOf(chapterKey: String): Long = layout.inventorySize(file(chapterKey)) + layout.inventorySize(downloads.translationManifestName(chapterKey))

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) {
        val keys = _keys.value
        layout.inventory().let { inventory -> keys.sumOf { (inventory[file(it)] ?: 0L) + (inventory[downloads.translationManifestName(it)] ?: 0L) } }
    }

    private fun saveIndex(keys: Set<String>) {
        val stream = indexFile.startWrite()
        try {
            stream.write(JSONArray(keys.toList()).toString().toByteArray())
            indexFile.finishWrite(stream)
        } catch (e: Throwable) { indexFile.failWrite(stream); throw e }
        _keys.value = keys
        _revision.value += 1
    }

    private fun saveCompleteIndex(keys: Set<String>, force: Boolean = false) {
        if (!force && keys == _completeKeys.value) return
        val stream = verifiedIndex.startWrite()
        try {
            stream.write(JSONArray(keys.toList()).toString().toByteArray(Charsets.UTF_8))
            verifiedIndex.finishWrite(stream)
            _completeKeys.value = keys
        } catch (e: Throwable) { verifiedIndex.failWrite(stream); throw e }
    }

    private fun markIndexDirty() = FileOutputStream(dirtyIndex).use { it.fd.sync() }

    private fun loadIndex(file: AtomicFile): Set<String>? = runCatching {
        val a = JSONArray(String(file.readFully(), Charsets.UTF_8))
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrNull()
}

internal fun translationSourceSignature(sources: List<String>): String =
    promptHash(sources.joinToString("") { "${it.length}:$it" })
