// SPDX-License-Identifier: GPL-3.0-only
// Candidate selection adapted from Kotatsu-Redo DeleteReadChaptersUseCase.
package dev.fuyu.app.manga

import java.util.concurrent.Semaphore
import kotlinx.coroutines.ensureActive

internal data class CleanupFacts(
    val downloads: List<MangaDownload>,
    val shelf: List<ShelfEntry>,
    val bookmarked: Set<Pair<String, Long>>,
    val protectedKeys: Set<String>,
    val verified: Set<String>,
)

internal fun downloadLocation(item: MangaDownload): String =
    item.externalFolder?.let { "external:$it" } ?: "local:${item.key}"

/** A partial directory is accepted only with its original, recorded ownership manifest. */
internal fun ownedFileSet(expected: Set<String>, actual: Set<String>, resuming: Boolean): Set<String>? =
    actual.takeIf { "manifest.json" in it && expected.containsAll(it) && (it == expected || resuming) }

internal fun cleanupCandidates(facts: CleanupFacts, titleKey: String? = null,
    automatic: Boolean = false, keep: Int = 0): List<MangaDownload> {
    val shelf = facts.shelf.associateBy { it.key }
    val locations = facts.downloads.groupBy(::downloadLocation)
    return facts.downloads.filter { item ->
        val entry = shelf[item.entry.key]
        val protectedLast = if (automatic && keep > 0) entry?.completedChapters?.toList()?.takeLast(keep).orEmpty() else emptyList()
        (titleKey == null || item.entry.key == titleKey) &&
            item.entry.source != LocalMangaSource.name && entry != null &&
            item.chapterId in entry.completedChapters && item.key !in facts.protectedKeys &&
            item.key in facts.verified && locations[downloadLocation(item)]?.size == 1 &&
            (!automatic || ((item.entry.key to item.chapterId) !in facts.bookmarked && item.chapterId !in protectedLast))
    }.distinctBy { it.key }
}

internal fun knownDownloadBytes(items: List<MangaDownload>): Long? {
    val physical = items.distinctBy(::downloadLocation)
    if (physical.any { it.bytes <= 0 }) return null
    return physical.fold(0L) { total, item ->
        if (Long.MAX_VALUE - total < item.bytes) return null
        total + item.bytes
    }
}

/** Migration and restore exclude cleanup. A cleanup already in progress finishes before either starts. */
internal object LibraryMaintenance {
    private val gate = Semaphore(1, true)
    fun <T> exclusive(block: () -> T): T {
        gate.acquire()
        return try { block() } finally { gate.release() }
    }
    suspend fun tryCleanup(block: suspend () -> Unit): Boolean {
        if (!gate.tryAcquire()) return false
        return try { block(); true } finally { gate.release() }
    }
}

internal data class CleanupResult(val removed: Int, val failed: Int, val skipped: Int)

internal suspend fun MangaRepository.cleanupDownloads(keys: Set<String>, automatic: Boolean): CleanupResult {
    var removed = 0
    var failed = 0
    var skipped = 0
    suspend fun eligible(key: String): Boolean {
        val prefs = readerPreferences.get()
        if (automatic && !prefs.autoCleanup) return false
        val facts = cleanupFacts(verifyOnly = key)
        return cleanupCandidates(facts, automatic = automatic, keep = prefs.cleanupKeep).any { it.key == key }
    }
    for (key in keys) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        try {
            if (!eligible(key)) { skipped++; continue }
            val result = downloads.removeOwned(key) {
                val prefs = readerPreferences.get()
                (!automatic || prefs.autoCleanup) && key !in downloads.inFlight &&
                    !downloads.movingStorage && key != activeReadingKey &&
                    shelf.entries.value.find { it.key == downloads.entries.value.find { d -> d.key == key }?.entry?.key }
                        ?.let { entry ->
                            val item = downloads.entries.value.find { it.key == key }
                            item != null && item.chapterId in entry.completedChapters &&
                                positions.get(entry.source, entry.id)?.chapterId != item.chapterId &&
                                (!automatic || (bookmarks.entries.value.none { b -> b.entry.key == entry.key && b.chapterId == item.chapterId } &&
                                    item.chapterId !in entry.completedChapters.toList().takeLast(prefs.cleanupKeep)))
                        } == true
            }
            if (result) removed++ else skipped++
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { failed++ }
    }
    return CleanupResult(removed, failed, skipped)
}

internal suspend fun MangaRepository.cleanupFacts(verifyOnly: String? = null): CleanupFacts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val items = downloads.entries.value.toList()
    val verified = items.filter { (verifyOnly == null || it.key == verifyOnly) && downloads.isOwned(it) }.mapTo(hashSetOf()) { it.key }
    val protected = downloads.inFlight.toMutableSet()
    activeReadingKey?.let(protected::add)
    val shelf = shelf.entries.value
    for (entry in shelf) positions.get(entry.source, entry.id)?.let { protected += mangaKey(entry.source, entry.id, it.chapterId) }
    CleanupFacts(items, shelf, bookmarks.entries.value.mapTo(hashSetOf()) { it.entry.key to it.chapterId }, protected, verified)
}

internal suspend fun MangaRepository.runCleanup(keys: Set<String>? = null, automatic: Boolean): CleanupResult {
    var result = CleanupResult(0, 0, keys?.size ?: 0)
    LibraryMaintenance.tryCleanup {
        val prefs = readerPreferences.get()
        if (!automatic || prefs.autoCleanup) {
            val candidates = cleanupCandidates(cleanupFacts(), automatic = automatic, keep = prefs.cleanupKeep)
            val requested = keys ?: candidates.mapTo(hashSetOf()) { it.key }
            result = cleanupDownloads(requested, automatic)
        }
    }
    return result
}

internal suspend fun MangaRepository.removeDownloads(keys: Set<String>): CleanupResult {
    var removed = 0
    var failed = 0
    var skipped = 0
    for (key in keys) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        try {
            if (downloads.removeOwned(key) { key != activeReadingKey }) removed++ else skipped++
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { failed++ }
    }
    return CleanupResult(removed, failed, skipped)
}
