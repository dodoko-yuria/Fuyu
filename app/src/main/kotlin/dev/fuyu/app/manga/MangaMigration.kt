// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.util.Locale

internal data class AlternativeValidation(val manga: Manga?, val failure: MatchFailure)

internal data class ChapterMatch(val from: MangaChapter, val to: MangaChapter, val byNumber: Boolean)

/** Match only unique identities. List position is never used to transfer reading data. */
internal fun matchChapters(from: List<MangaChapter>, to: List<MangaChapter>, numbers: Boolean): List<ChapterMatch> {
    fun title(c: MangaChapter) = c.title.orEmpty().trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    fun number(c: MangaChapter): Pair<Int, Float>? =
        if (c.number.isFinite() && c.number >= 0f) c.volume to c.number else null
    val oldTitles = from.groupBy(::title)
    val newTitles = to.groupBy(::title)
    val oldNumbers = from.filter { number(it) != null }.groupBy(::number)
    val newNumbers = to.filter { number(it) != null }.groupBy(::number)
    val used = hashSetOf<Long>()
    val matches = linkedMapOf<Long, ChapterMatch>()
    for (chapter in from) {
        val name = title(chapter)
        val candidate = newTitles[name]?.singleOrNull() ?: continue
        if (name.isBlank() || oldTitles[name]?.size != 1) continue
        if (number(chapter) != null && number(candidate) != null && number(chapter) != number(candidate)) continue
        if (used.add(candidate.id)) matches[chapter.id] = ChapterMatch(chapter, candidate, false)
    }
    if (numbers) for (chapter in from) {
        val n = number(chapter) ?: continue
        if (chapter.id in matches || oldNumbers[n]?.size != 1) continue
        val candidate = newNumbers[n]?.singleOrNull() ?: continue
        if (used.add(candidate.id)) matches[chapter.id] = ChapterMatch(chapter, candidate, true)
    }
    return matches.values.toList()
}

internal data class MigrationStatus(val canMove: Boolean, val matched: Int, val required: Int, val uncertain: Boolean = false)

/** Copies data first. The original is removed only after the destination has been saved. */
internal class MangaMigration(private val repository: MangaRepository) {
    fun status(from: Manga, to: Manga, matches: List<ChapterMatch>): MigrationStatus {
        val fromKey = mangaKey(from.source.name, from.id)
        val entry = repository.shelf.entries.value.find { it.key == fromKey }
        val required = entry?.completedChapters.orEmpty() + repository.positions.savedChapters(from) +
            repository.bookmarks.entries.value.filter { it.entry.key == fromKey }.map { it.chapterId } +
            listOfNotNull(repository.positions.get(from.source.name, from.id)?.chapterId)
        val ids = matches.mapTo(hashSetOf()) { it.from.id }
        val uncertain = matches.any { it.byNumber && it.from.id in required } ||
            required.any { repository.positions.hasPageProgress(from.source.name, from.id, it) } ||
            repository.bookmarks.entries.value.any { it.entry.key == fromKey && it.pageIndex != null && (it.pageIndex > 0 || it.offset > 0f) }
        return MigrationStatus(entry?.favorite == true && fromKey != mangaKey(to.source.name, to.id) &&
            matches.isNotEmpty() && required.all { it in ids } && !uncertain, matches.size, required.size, uncertain)
    }

    @Synchronized fun execute(from: Manga, to: Manga, matches: List<ChapterMatch>, move: Boolean) =
        LibraryMaintenance.exclusive { executeLocked(from, to, matches, move) }

    private fun executeLocked(from: Manga, to: Manga, matches: List<ChapterMatch>, move: Boolean) {
        val fromKey = mangaKey(from.source.name, from.id)
        val toKey = mangaKey(to.source.name, to.id)
        require(fromKey != toKey)
        val original = repository.shelf.entries.value.find { it.key == fromKey } ?: error("Original unavailable")
        require(original.favorite)
        if (move) require(status(from, to, matches).canMove)
        val mapping = matches.associate { it.from.id to it.to }
        val marks = repository.bookmarks.entries.value.filter { it.entry.key == fromKey }
        val targetRead = original.completedChapters.mapNotNullTo(hashSetOf()) { mapping[it]?.id }
        repository.shelf.merge(to, original, targetRead)
        repository.positions.copyPages(from, to, matches)
        repository.bookmarks.copyTo(to, marks, mapping, removeOriginal = false)
        val overrides = repository.overrides.entries.value
        if (toKey !in overrides) overrides[fromKey]?.let { repository.overrides.save(toKey, it) }
        repository.titlePreferences.copyIfAbsent(from, to)
        repository.updates.copyIfAbsent(fromKey, toKey)
        val categories = repository.categories.state.value
        repository.categories.assign(toKey, categories.assignments[toKey].orEmpty() + categories.assignments[fromKey].orEmpty())
        if (move) {
            repository.bookmarks.copyTo(to, marks, mapping, removeOriginal = true)
            repository.positions.removePages(from, matches)
            repository.shelf.removeMigrated(fromKey)
            repository.categories.forget(fromKey)
        }
    }
}
