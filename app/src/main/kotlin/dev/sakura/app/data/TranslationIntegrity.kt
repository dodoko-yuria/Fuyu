package dev.sakura.app.data

internal enum class SegmentStatus { VALID, SUSPICIOUS, DAMAGED, MISSING }
internal data class SegmentCheck(val status: SegmentStatus, val reason: String = "")

/** No network calls. Structural failures are definitive; linguistic checks are conservative heuristics. */
internal object TranslationIntegrity {
    val marker = Regex("""⟦SKR(/?)([FN])([0-9]+)⟧""")
    private val url = Regex("""https?://[^\s<>"⟦⟧]+""")
    private val words = Regex("""[\p{L}\p{N}]+""")
    private val refusal = Regex("""^(?:as an ai|i (?:cannot|can't|am unable to) translate|я не могу перевести|here is (?:the|your) translation|вот (?:ваш|готовый) перевод)(?![\p{L}\p{N}_])""")

    fun plain(value: String): String = marker.replace(value) { if (it.groupValues[2] == "N") "\n" else "" }

    fun markersMatch(original: String, translated: String): Boolean {
        val expected = marker.findAll(original).map { it.value }.groupingBy { it }.eachCount()
        val actual = marker.findAll(translated).map { it.value }.groupingBy { it }.eachCount()
        if (expected != actual || "⟦SKR" in marker.replace(translated, "")) return false
        var opened: String? = null
        var openedAt = 0
        for (m in marker.findAll(translated)) {
            if (m.groupValues[2] == "N") {
                if (m.groupValues[1].isNotEmpty()) return false
                continue
            }
            val id = m.groupValues[3]
            if (m.groupValues[1].isEmpty()) {
                if (opened != null) return false
                opened = id
                openedAt = m.range.last + 1
            } else {
                if (opened != id || plain(translated.substring(openedAt, m.range.first)).isBlank()) return false
                opened = null
            }
        }
        return opened == null
    }

    fun check(original: String, translated: String?, target: String): SegmentCheck {
        if (translated.isNullOrBlank()) return if (original.isBlank() && translated != null) SegmentCheck(SegmentStatus.VALID) else SegmentCheck(SegmentStatus.MISSING, "empty")
        if (!markersMatch(original, translated)) return SegmentCheck(SegmentStatus.DAMAGED, "format-markers")
        val source = plain(original).trim()
        val result = plain(translated).trim()
        if (result.isBlank() && source.isNotBlank()) return SegmentCheck(SegmentStatus.MISSING, "empty")
        if (url.findAll(source).map { it.value.trimEnd('.', ',', ')', '!', '?') }.sorted().toList() !=
            url.findAll(result).map { it.value.trimEnd('.', ',', ')', '!', '?') }.sorted().toList())
            return SegmentCheck(SegmentStatus.DAMAGED, "url")
        // Android ICU rejects JVM-only inline Unicode flags. Normalize case explicitly.
        if (refusal.containsMatchIn(result.lowercase(java.util.Locale.ROOT)) && !refusal.containsMatchIn(source.lowercase(java.util.Locale.ROOT)))
            return SegmentCheck(SegmentStatus.SUSPICIOUS, "service-text")
        val originalWords = words.findAll(source).count()
        val outputWords = words.findAll(result).count()
        val comparable = source.any { it in 'a'..'z' || it in 'A'..'Z' } &&
            (target.substringBefore('-') in setOf("ru", "uk", "be", "bg", "en", "de", "fr", "es", "it", "pt", "pl"))
        val sourceEnd = source.trimEnd('"', '\'', '»', '”', '’', ')', ']').lastOrNull()
        val resultEnd = result.trimEnd('"', '\'', '»', '”', '’', ')', ']').lastOrNull()
        val ended = sourceEnd in listOf('.', '!', '?') && !source.endsWith("...") && !source.endsWith("…")
        val missingEnd = resultEnd !in listOf('.', '!', '?', '…')
        if (comparable && originalWords >= 5 && missingEnd &&
            ((result.length * 3 < source.length && outputWords * 2 < originalWords) ||
                (ended && result.length * 100 < source.length * 66 && outputWords * 4 <= originalWords * 3)))
            return SegmentCheck(SegmentStatus.SUSPICIOUS, "possible-truncation")
        if (target.substringBefore('-') in setOf("ru", "uk", "be", "bg") && originalWords >= 5 &&
            outputWords >= 3 && result.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC } == 0 &&
            source.any { it.isLetter() })
            return SegmentCheck(SegmentStatus.SUSPICIOUS, "target-language")
        return SegmentCheck(SegmentStatus.VALID)
    }

    /** Conservative budget in characters, reducing payload for long prompts. */
    fun inputBudget(promptChars: Int): Int = (6000 - promptChars / 4).coerceIn(1200, 6000)

    fun inputCost(text: String): Int = text.length + 32 + text.sumOf { character ->
        when (character) {
            '&' -> 4
            '<', '>' -> 3
            '"', '\\', '\n', '\r', '\t' -> 1
            else -> 0
        }
    }

    fun pack(items: List<Pair<Int, String>>, maxCount: Int, budget: Int): List<List<Pair<Int, String>>> {
        val chunks = mutableListOf<List<Pair<Int, String>>>()
        var current = mutableListOf<Pair<Int, String>>()
        var chars = 0
        for (item in items) {
            val cost = inputCost(item.second)
            if (current.isNotEmpty() && (current.size >= maxCount.coerceAtLeast(1) || chars + cost > budget)) {
                chunks.add(current)
                current = mutableListOf()
                chars = 0
            }
            current.add(item)
            chars += cost
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    /** Split only on whitespace outside format markers/URLs. The separators are retained verbatim. */
    fun split(text: String, budget: Int): List<Pair<String, String>> {
        val limit = budget.coerceAtLeast(256)
        if (text.length <= limit) return listOf(text to "")
        val boundaries = ArrayList<MatchResult>()
        val protected = marker.findAll(text).toList()
        var pos = 0
        var opened = false
        for (space in Regex("""\s+""").findAll(text)) {
            while (pos < protected.size && protected[pos].range.last < space.range.first) {
                val m = protected[pos++]
                if (m.groupValues[2] == "F") opened = m.groupValues[1].isEmpty()
            }
            if (!opened) boundaries.add(space)
        }
        val out = ArrayList<Pair<String, String>>()
        var start = 0
        var firstAvailable = 0
        while (text.length - start > limit) {
            while (firstAvailable < boundaries.size && boundaries[firstAvailable].range.first <= start) firstAvailable++
            var next = firstAvailable
            var preferred: MatchResult? = null
            while (next < boundaries.size && boundaries[next].range.first - start <= limit) {
                val space = boundaries[next++]
                if (space.range.first - start >= limit / 2 && text[space.range.first - 1] in ".!?;:") preferred = space
            }
            val cut = preferred ?: boundaries.getOrNull((next - 1).coerceAtLeast(firstAvailable)) ?: break
            out.add(text.substring(start, cut.range.first) to cut.value)
            start = cut.range.last + 1
        }
        if (start < text.length) out.add(text.substring(start) to "")
        return out.ifEmpty { listOf(text to "") }
    }
}
