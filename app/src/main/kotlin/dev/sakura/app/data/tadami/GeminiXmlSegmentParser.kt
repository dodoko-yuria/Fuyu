// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

/** Parse only explicitly closed, uniquely identified protocol segments.
 * Never infer a segment from the end of the response or line count.
 */
internal object GeminiXmlSegmentParser {
    private val tokens = Regex("""(?i)</?\s*s(?=[\s/>]|$)[^>]*>""")
    private val opening = Regex("""(?i)<s\s+i\s*=\s*(?:"([0-9]+)"|'([0-9]+)')\s*>""")
    private val closing = Regex("""(?i)</s\s*>""")
    private val entities = Regex("""&(?:amp|lt|gt|quot|apos|nbsp|#[0-9]{1,7}|#x[0-9a-fA-F]{1,6});""")

    private val rawMarkup = Regex("""(?i)<\s*/?\s*[a-z][^<>]*>""")
    private val reasoning = Regex("""(?is)<(think|analysis)\b[^>]*>.*?(?:</\1\s*>|\z)""")

    fun parse(rawResponse: String, expectedCount: Int): List<String?> {
        if (expectedCount <= 0) return emptyList()
        val out = MutableList<String?>(expectedCount) { null }
        val seen = HashSet<Int>()
        val invalid = HashSet<Int>()
        var active: Int? = null
        var bodyStart = 0
        var lastClosed: Int? = null
        val reasoningRanges = reasoning.findAll(rawResponse).map { it.range }.toList()
        for (token in tokens.findAll(rawResponse)) {
            if (reasoningRanges.any { token.range.first in it }) continue
            val start = opening.matchEntire(token.value)
            if (start != null) {
                active?.let { invalid.add(it) }
                val id = start.groupValues[1].ifEmpty { start.groupValues[2] }.toIntOrNull()
                active = id
                bodyStart = token.range.last + 1
                lastClosed = null
                if (id != null && !seen.add(id)) invalid.add(id)
            } else if (closing.matches(token.value)) {
                val id = active
                if (id == null) {
                    // An extra close after a recovered inner segment is ambiguous nesting.
                    lastClosed?.let { invalid.add(it) }
                } else {
                    if (id in out.indices && id !in invalid) {
                        val raw = rawResponse.substring(bodyStart, token.range.first).trim()
                        if (!rawMarkup.containsMatchIn(raw)) out[id] = decode(raw).takeIf { it.isNotBlank() }
                    }
                    lastClosed = id
                }
                active = null
            } else {
                active?.let { invalid.add(it) }
                active = null
                lastClosed = null
            }
        }
        active?.let { invalid.add(it) }
        invalid.forEach { if (it in out.indices) out[it] = null }
        return out
    }

    /** Decode once, after protocol parsing; escaped literal tags never become delimiters. */
    private fun decode(text: String): String = entities.replace(text) { match ->
        when (val value = match.value) {
            "&amp;" -> "&"
            "&lt;" -> "<"
            "&gt;" -> ">"
            "&quot;" -> "\""
            "&apos;" -> "'"
            "&nbsp;" -> "\u00a0"
            else -> {
                val body = value.substring(2, value.length - 1)
                val code = if (body.startsWith("x")) body.drop(1).toIntOrNull(16) else body.toIntOrNull()
                if (code != null && Character.isValidCodePoint(code) && code !in 0xD800..0xDFFF && code != 0)
                    String(Character.toChars(code)) else value
            }
        }
    }
}
