package dev.sakura.app.data

import android.content.Context
import android.util.AtomicFile
import dev.sakura.plugin.ChapterIdentity
import dev.sakura.plugin.NovelDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Reading identities survive page-cache eviction. Each novel has an independently loaded ownership map. */
internal class ChapterIdentityStore(context: Context) {
    private val directory = File(context.filesDir, "chapter_identities")
    private val preferences = NovelPrefs(context)

    suspend fun identify(pluginId: String, path: String, novel: NovelDetails, previous: NovelDetails?): NovelDetails =
        withContext(Dispatchers.IO) {
            val key = libraryKey(pluginId, path)
            val hash = promptHash(key)
            locks[Math.floorMod(hash.hashCode(), locks.size)].withLock {
                val file = File(directory, "$hash.json")
                val stored = if (file.exists() || File(file.path + ".bak").exists()) {
                    val data = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
                    require(data.getString("novel") == key)
                    val owners = data.getJSONObject("owners")
                    owners.keys().asSequence().associateWith { owners.getString(it) }
                } else emptyMap()
                val chapters = ChapterIdentity.distinct(
                    novel.chapters, previous?.chapters.orEmpty(), preferences.translator(pluginId, path), stored,
                )
                val owners = stored.toMutableMap()
                for (chapter in chapters) {
                    if (chapter.scanlator != null && ChapterIdentity.sourcePath(chapter.path) == chapter.path)
                        owners.putIfAbsent(chapter.path, chapter.scanlator.orEmpty())
                }
                // An unlabeled branch can also own a shared legacy path.
                chapters.groupBy { ChapterIdentity.sourcePath(it.path) }.values.filter { it.size > 1 }.forEach { group ->
                    group.firstOrNull { ChapterIdentity.sourcePath(it.path) == it.path }?.let {
                        owners.putIfAbsent(it.path, it.scanlator.orEmpty())
                    }
                }
                if (owners != stored) {
                    check(directory.isDirectory || directory.mkdirs())
                    writeAtomic(file, JSONObject().put("novel", key).put("owners", JSONObject(owners)).toString())
                }
                novel.copy(chapters = chapters)
            }
        }

    private companion object {
        val locks = Array(32) { Mutex() }
    }
}
