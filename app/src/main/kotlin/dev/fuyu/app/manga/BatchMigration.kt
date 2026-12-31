// SPDX-License-Identifier: GPL-3.0-only
// Source comparison and planning adapted from Kotatsu-Redo SourceReplacementPlannerUseCase.
package dev.fuyu.app.manga

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.net.SocketTimeoutException
import kotlin.math.abs

internal enum class MatchFailure { NONE, NO_MATCH, TIMEOUT, AUTH, ERROR }
internal data class MatchEvidence(val score: Double, val confident: Boolean)
private val genericChapter = Regex("(chapter|ch\\.?|глава|эпизод|episode|vol\\.?|том)?[ .#-]*[0-9.,]+")
internal fun batchChapterMatches(from: List<MangaChapter>, to: List<MangaChapter>, numbers: Boolean): List<ChapterMatch> =
    matchChapters(from, to, numbers).mapNotNull { match ->
        val name = searchIdentity(match.from.title.orEmpty())
        val generic = name.isBlank() || genericChapter.matches(name)
        if (generic && !numbers) null else if (generic) match.copy(byNumber = true) else match
    }
internal data class ChapterGroup(val branch: String?, val translator: String)
internal fun chapterGroups(chapters: List<MangaChapter>): List<ChapterGroup> =
    chapters.map { ChapterGroup(it.branch, chapterTranslator(it)) }.distinct()
internal fun groupChapters(chapters: List<MangaChapter>, group: ChapterGroup?): List<MangaChapter> =
    if (group == null) chapters else chapters.filter { it.branch == group.branch && chapterTranslator(it) == group.translator }

internal fun assessMigration(original: ShelfEntry, candidate: Manga, originalDetails: Manga? = null): MatchEvidence {
    val oldTitles = (originalDetails?.altTitles.orEmpty() + original.title).mapTo(hashSetOf(), ::searchIdentity)
    val titles = (candidate.altTitles + candidate.title).mapTo(hashSetOf(), ::searchIdentity)
    val title = oldTitles.intersect(titles).isNotEmpty()
    val authors = original.authors.mapTo(hashSetOf(), ::searchIdentity)
        .intersect(candidate.authors.mapTo(hashSetOf(), ::searchIdentity)).isNotEmpty()
    val oldChapters = originalDetails?.chapters.orEmpty()
    val newChapters = candidate.chapters.orEmpty()
    val named = if (oldChapters.isEmpty() || newChapters.isEmpty()) 0 else
        matchChapters(oldChapters, newChapters, false).count {
            val name = searchIdentity(it.from.title.orEmpty())
            name.length >= 4 && !genericChapter.matches(name)
        }
    val count = if (original.chapterCount > 0 && newChapters.isNotEmpty())
        1.0 / (1.0 + abs(original.chapterCount - newChapters.size).toDouble() / original.chapterCount) else 0.0
    val score = (if (title) .55 else 0.0) + (if (authors) .3 else 0.0) +
        minOf(named, 3) * .05 + count * .05
    return MatchEvidence(score, title && (authors || named >= 2))
}

internal fun migrationFailure(error: Throwable): MatchFailure {
    val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(8).toList()
    return when {
        causes.any { it is AuthRequiredException || it is HttpStatusException && it.statusCode in setOf(401, 403) } -> MatchFailure.AUTH
        causes.any { it is SocketTimeoutException || it is TimeoutCancellationException } -> MatchFailure.TIMEOUT
        else -> MatchFailure.ERROR
    }
}
internal data class SourceComparison(val source: ParserMangaSource, val sample: Int, val matches: Int,
    val quality: Double, val failures: Map<MatchFailure, Int>)
internal data class BatchCandidate(val manga: Manga, val evidence: MatchEvidence)
internal data class BatchRow(val entry: ShelfEntry, val original: Manga?, val candidates: List<BatchCandidate>,
    val failure: MatchFailure = MatchFailure.NONE, val choice: Int? = null,
    val fromGroup: ChapterGroup? = null, val toGroup: ChapterGroup? = null,
    val numbers: Boolean = false, val confirmed: Boolean = false) {
    val target get() = choice?.let { candidates.getOrNull(it)?.manga }
    val matches get() = if (original == null || target == null) emptyList() else batchChapterMatches(
        groupChapters(original.chapters.orEmpty(), fromGroup), groupChapters(target?.chapters.orEmpty(), toGroup), numbers)
    val needsGroups get() = chapterGroups(original?.chapters.orEmpty()).size > 1 && fromGroup == null ||
        chapterGroups(target?.chapters.orEmpty()).size > 1 && toGroup == null
}
internal data class BatchResult(val entry: ShelfEntry, val result: String)

internal fun comparisonSample(entries: List<ShelfEntry>, limit: Int = 20): List<ShelfEntry> {
    val unique = entries.distinctBy { it.key }.sortedBy { searchIdentity(it.title) }
    if (unique.size <= limit) return unique
    return (0 until limit).map { unique[it * (unique.size - 1) / (limit - 1)] }
}

/** Network work is cancellable, serial per site, and never writes to the library. */
internal class BatchMigrationPlanner(
    private val search: suspend (ParserMangaSource, String) -> List<Manga>,
    private val details: suspend (Manga) -> Manga,
    private val restore: (ShelfEntry) -> Manga?,
) {
    private val sites = Semaphore(3)
    private suspend fun searchSafely(source: ParserMangaSource, title: String): Pair<List<Manga>, MatchFailure> {
        val result = try {
            withTimeoutOrNull(15_000L) { search(source, title) } ?: return emptyList<Manga>() to MatchFailure.TIMEOUT
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { return emptyList<Manga>() to migrationFailure(e) }
        return result to if (result.isEmpty()) MatchFailure.NO_MATCH else MatchFailure.NONE
    }
    suspend fun compare(entries: List<ShelfEntry>, sources: List<ParserMangaSource>): List<SourceComparison> = coroutineScope {
        val sample = comparisonSample(entries)
        sources.distinctBy { it.name }.map { source -> async {
            sites.withPermit {
                var count = 0
                var quality = 0.0
                val failures = mutableMapOf<MatchFailure, Int>()
                for (entry in sample) {
                    ensureActive()
                    val (found, failure) = searchSafely(source, entry.title)
                    val best = found.filter { it.source.name == source.name }.maxOfOrNull { assessMigration(entry, it).score } ?: 0.0
                    if (best >= .55) { count++; quality += best }
                    else {
                        val reason = if (failure == MatchFailure.NONE) MatchFailure.NO_MATCH else failure
                        failures[reason] = (failures[reason] ?: 0) + 1
                    }
                    if (failures.containsKey(MatchFailure.AUTH)) break
                }
                SourceComparison(source, sample.size, count, if (count > 0) quality / count else 0.0, failures)
            }
        } }.awaitAll().sortedWith(compareByDescending<SourceComparison> { it.matches }.thenByDescending { it.quality }
            .thenBy { it.source.name })
    }

    suspend fun prepare(entries: List<ShelfEntry>, sources: List<ParserMangaSource>): List<BatchRow> = coroutineScope {
        val originals = entries.distinctBy { it.key }.map { entry -> async {
            sites.withPermit {
                try {
                    val manga = restore(entry) ?: return@withPermit Triple(entry, null, MatchFailure.ERROR)
                    val full = withTimeoutOrNull(20_000L) { details(manga) }
                    Triple(entry, full, if (full == null) MatchFailure.TIMEOUT else MatchFailure.NONE)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Triple(entry, null, migrationFailure(e)) }
            }
        } }.awaitAll()
        val bySource = sources.distinctBy { it.name }.map { source -> async {
            sites.withPermit {
                val results = mutableMapOf<String, Pair<List<BatchCandidate>, MatchFailure>>()
                for ((entry, original, _) in originals) {
                    ensureActive()
                    if (original == null) continue
                    val (found, failure) = searchSafely(source, entry.title)
                    val candidates = found.filter { it.source.name == source.name }.distinctBy { it.id }
                        .map { it to assessMigration(entry, it, original).score }.sortedByDescending { it.second }
                        .filter { it.second >= .55 }.take(3).mapNotNull { (brief, _) ->
                            try {
                                val full = withTimeoutOrNull(20_000L) { details(brief) } ?: return@mapNotNull null
                                BatchCandidate(full, assessMigration(entry, full, original))
                            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        }.sortedByDescending { it.evidence.score }
                    results[entry.key] = candidates to if (candidates.isNotEmpty()) MatchFailure.NONE
                        else if (failure == MatchFailure.NONE) MatchFailure.NO_MATCH else failure
                }
                results
            }
        } }.awaitAll()
        originals.map { (entry, original, failure) ->
            if (original == null) BatchRow(entry, null, emptyList(), failure)
            else {
                val parts = bySource.mapNotNull { it[entry.key] }
                val candidates = parts.flatMap { it.first }.sortedByDescending { it.evidence.score }
                val best = candidates.firstOrNull()
                val unique = best != null && best.evidence.confident &&
                    (candidates.size == 1 || best.evidence.score - candidates[1].evidence.score >= .15)
                val fromGroups = chapterGroups(original.chapters.orEmpty())
                val toGroups = chapterGroups(best?.manga?.chapters.orEmpty())
                BatchRow(entry, original, candidates, if (candidates.isEmpty()) parts.map { it.second }
                    .firstOrNull { it != MatchFailure.NO_MATCH } ?: MatchFailure.NO_MATCH else MatchFailure.NONE,
                    choice = if (unique) 0 else null, fromGroup = fromGroups.singleOrNull(), toGroup = toGroups.singleOrNull())
            }
        }
    }
}
