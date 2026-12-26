package dev.sakura.app.ui.search

import java.util.Locale

/** Rank locally without dropping remote results: plugins remain responsible for network search. */
internal class SearchRelevance(query: String) {
    private val term = normalize(query)
    private val tokens = term.split(' ').filter { it.isNotEmpty() }

    private val scores = HashMap<String, Int>()
    private val distanceRows by lazy(LazyThreadSafetyMode.NONE) { Array(2) { IntArray(term.length + 1) } }
    fun score(title: String): Int {
        scores[title]?.let { return it }
        val result = computeScore(title)
        if (scores.size < 4096) scores[title] = result
        return result
    }

    private fun computeScore(title: String): Int {
        val text = normalize(title)
        if (term.isEmpty() || text.isEmpty()) return 2000
        if (text == term) return 0
        val lengthPenalty = (text.length - term.length).coerceIn(0, 99)
        if (text.startsWith(term)) return 100 + lengthPenalty
        if (text.contains(term)) return 200 + lengthPenalty
        if (tokens.size > 1 && tokens.all { text.contains(it) }) return 300 + lengthPenalty

        if (term.length < 3 || term.length > 160) return 2000
        val limit = (term.length / 5).coerceIn(1, 8)
        var edits = distance(text, limit)
        if (tokens.size == 1) {
            for (word in text.split(' ')) {
                if (edits == 0) break
                edits = minOf(edits, distance(word, limit))
            }
        }
        return if (edits <= limit) 400 + edits * 10 + lengthPenalty else 2000
    }

    fun matches(title: String): Boolean = score(title) < 1000

    private fun normalize(value: String): String = value.take(512).lowercase(Locale.ROOT)
        .replace('ё', 'е').replace(NON_WORD, " ").trim()

    /** Two-row Levenshtein, bounded by the maximum accepted typo count. */
    private fun distance(text: String, limit: Int): Int {
        val tooFar = limit + 1
        if (kotlin.math.abs(text.length - term.length) > limit) return tooFar
        var previous = distanceRows[0]
        var current = distanceRows[1]
        for (column in 0..minOf(term.length, tooFar)) previous[column] = column
        for (row in 1..text.length) {
            val first = maxOf(1, row - limit)
            val last = minOf(term.length, row + limit)
            current[first - 1] = if (first == 1) minOf(row, tooFar) else tooFar
            var best = current[first - 1]
            for (column in first..last) {
                val substitution = if (text[row - 1] == term[column - 1]) 0 else 1
                val value = minOf(previous[column] + 1, current[column - 1] + 1, previous[column - 1] + substitution)
                current[column] = value
                best = minOf(best, value)
            }
            if (best > limit) return tooFar
            if (last < term.length) current[last + 1] = tooFar
            val swap = previous
            previous = current
            current = swap
        }
        return previous[term.length]
    }

    private companion object {
        val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    }
}
