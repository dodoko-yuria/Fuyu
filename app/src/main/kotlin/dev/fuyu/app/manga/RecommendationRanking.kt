// SPDX-License-Identifier: GPL-3.0-only
// Ranking and work resolution adapted from Kotatsu-Redo SuggestionRanking and WorkResolution.
package dev.fuyu.app.manga

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

internal fun searchIdentity(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

internal data class WorkIdentity(
    val key: String, val provider: String, val title: String, val aliases: Set<String> = emptySet(),
    val authors: Set<String> = emptySet(), val ids: Set<String> = emptySet(), val genres: Set<String> = emptySet(),
    val format: String? = null,
)
internal data class ReadingEvidence(val genres: Set<String>, val lastRead: Long, val progress: Float, val favorite: Boolean)
internal data class RankedIdentity(val work: WorkIdentity, val score: Double)
internal data class ResolvedWork(val variants: List<WorkIdentity>, val score: Double) {
    val primary get() = variants.first()
}

internal fun sameWork(a: WorkIdentity, b: WorkIdentity): Boolean {
    if (a.key == b.key || a.ids.intersect(b.ids).isNotEmpty()) return true
    if (a.format != null && b.format != null && !a.format.equals(b.format, true)) return false
    val titles = (a.aliases + a.title).mapTo(hashSetOf(), ::searchIdentity)
    val authors = a.authors.mapTo(hashSetOf(), ::searchIdentity).intersect(b.authors.mapTo(hashSetOf(), ::searchIdentity))
    return authors.isNotEmpty() && (b.aliases + b.title).any { searchIdentity(it) in titles }
}

internal fun rankWorks(candidates: List<WorkIdentity>, evidence: List<ReadingEvidence>, personal: Boolean,
    now: Long, count: Int = candidates.size): List<ResolvedWork> {
    val groups = mutableListOf<MutableList<WorkIdentity>>()
    for (work in candidates.distinctBy { it.key }) {
        // Require agreement with every member to avoid joining unrelated works through an ambiguous alias.
        val group = groups.firstOrNull { it.all { other -> sameWork(other, work) } }
        if (group == null) groups += mutableListOf(work) else group += work
    }
    fun score(work: WorkIdentity): Double {
        if (!personal) return 1.0
        val genres = work.genres.mapTo(hashSetOf(), ::normalizedGenre)
        return 1.0 + evidence.sumOf { seed ->
            val tags = seed.genres.mapTo(hashSetOf(), ::normalizedGenre)
            val overlap = if (tags.isEmpty() || genres.isEmpty()) 0.0 else
                genres.intersect(tags).size.toDouble() / max(genres.size, tags.size)
            val ageDays = if (seed.lastRead <= 0) 365.0 else (now - seed.lastRead).coerceAtLeast(0) / 86_400_000.0
            val recency = 1.0 / (1.0 + ageDays / 45.0)
            overlap * (0.25 + 0.75 * recency) * (0.5 + seed.progress.coerceIn(0f, 1f)) *
                if (seed.favorite) 1.15 else 1.0
        }
    }
    val pool = groups.map { group -> ResolvedWork(group.sortedByDescending(::score), group.maxOf(::score)) }
        .sortedWith(compareByDescending<ResolvedWork> { it.score }.thenBy { it.primary.key }).toMutableList()
    val result = mutableListOf<ResolvedWork>()
    val providers = mutableMapOf<String, Int>()
    val genres = mutableMapOf<String, Int>()
    while (pool.isNotEmpty() && result.size < count) {
        val window = result.size < 12
        val best = pool.maxByOrNull { item ->
            val providerPenalty = if (window) (providers[item.primary.provider] ?: 0) * .12 else 0.0
            val genrePenalty = if (window) item.primary.genres.maxOfOrNull { (genres[normalizedGenre(it)] ?: 0) * .05 } ?: 0.0 else 0.0
            item.score / (1.0 + providerPenalty + genrePenalty)
        } ?: break
        pool.remove(best)
        result += best
        providers[best.primary.provider] = (providers[best.primary.provider] ?: 0) + 1
        best.primary.genres.forEach { val key = normalizedGenre(it); genres[key] = (genres[key] ?: 0) + 1 }
    }
    return result
}
