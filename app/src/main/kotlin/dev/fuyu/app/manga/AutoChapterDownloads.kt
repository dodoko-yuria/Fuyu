// SPDX-License-Identifier: GPL-3.0-only
// New-chapter scheduling follows Kotatsu-Redo's automatic download behaviour.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.koitharu.kotatsu.parsers.model.Manga

internal class AutoChapterDownloads(context: Context) {
    private val prefs = context.roomPreferences("fuyu_auto_download_seen")
    fun clear() { prefs.edit().clear().apply() }
    fun seen(key: String): Set<Long>? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching { val a = JSONArray(raw); (0 until a.length()).mapTo(hashSetOf()) { a.getLong(it) } }.getOrNull()
    }
    fun save(key: String, ids: Set<Long>) { prefs.edit().putString(key, JSONArray(ids.toList()).toString()).apply() }
}

internal suspend fun MangaRepository.downloadNewChapters(manga: Manga, entry: ShelfEntry, p: ReaderPreferences) {
    if (!p.autoDownload || !hasNetwork() || (p.autoUnmetered && metered()) ||
        (p.autoSources.isNotEmpty() && entry.source !in p.autoSources) || entry.source == LocalMangaSource.name) return
    if (p.autoCategories.isNotEmpty() && categories.state.value.membership(entry.key).none { it in p.autoCategories }) return
    val options = titlePreferences.get(manga.source.name, manga.id)
    val all = manga.chapters.orEmpty()
    val branch = options.branch ?: all.firstOrNull()?.let(::chapterBranch).orEmpty()
    val inBranch = all.filter { chapterBranch(it) == branch }
    val translator = options.translator ?: translatorCounts(inBranch).firstOrNull()?.first.orEmpty()
    val chapters = inBranch.filter { chapterTranslator(it) == translator }.distinctBy { it.id }
    if (chapters.isEmpty()) return
    val key = mangaKey(entry.key, branch, translator)
    val ids = chapters.mapTo(hashSetOf()) { it.id }
    val previous = autoChapters.seen(key)
    if (previous == null) { autoChapters.save(key, ids); return }
    val done = previous.toMutableSet()
    val downloaded = downloads.entries.value.filter { it.entry.key == entry.key }.mapTo(hashSetOf()) { it.chapterId }
    for (chapter in chapters.filter { it.id !in previous }) {
        if (chapter.id in entry.completedChapters || chapter.id in downloaded) { done.add(chapter.id); continue }
        val free = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0)
        if (free < p.autoMinFreeMb * 1024L * 1024L) break
        try {
            download(manga, chapter) { _, _ -> }
            done.add(chapter.id)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Retry this chapter at the next check. */ }
    }
    autoChapters.save(key, done.intersect(ids) + (previous intersect ids))
}
