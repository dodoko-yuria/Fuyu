package dev.sakura.app.data

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import dev.sakura.app.ui.reader.Block

/** Stable source indices and protected runs. Offsets are rebuilt from returned markers, not copied. */
object TranslationBlocks {
    internal const val LINK_TAG = "sakura-link"
    internal const val MARKUP_TAG = "sakura-markup"
    internal val INLINE_TAGS = setOf(
        "a", "span", "b", "strong", "i", "em", "u", "ins", "s", "strike", "del", "cite",
        "ruby", "rt", "rp", "sup", "sub", "code", "small", "mark", "q", "abbr", "time",
        "math", "mrow", "mfrac", "msqrt", "msub", "msup", "msubsup", "mi", "mn", "mo", "mtext",
    )
    internal val INLINE_ATTRIBUTES = setOf("style", "dir", "lang", "title")
    internal data class Run(val start: Int, val end: Int, val style: SpanStyle, val link: String?, val markup: String?)
    private data class Encoded(val text: String, val formats: List<Run>)

    fun positions(blocks: List<Block>): List<Int> =
        blocks.indices.filter { blocks[it] is Block.Paragraph || blocks[it] is Block.Heading }

    internal fun runs(text: AnnotatedString): List<Run> {
        val links = text.getStringAnnotations(LINK_TAG, 0, text.length)
        val markup = text.getStringAnnotations(MARKUP_TAG, 0, text.length)
        val boundaries = (listOf(0, text.length) + text.spanStyles.flatMap { listOf(it.start, it.end) } +
            (links + markup).flatMap { listOf(it.start, it.end) }).distinct().sorted()
        val out = ArrayList<Run>()
        for ((start, end) in boundaries.zipWithNext()) {
            if (start >= end) continue
            val style = text.spanStyles.filter { it.start <= start && it.end >= end }
                .fold(SpanStyle()) { acc, range -> acc.merge(range.item) }
            val link = links.firstOrNull { it.start <= start && it.end >= end }?.item
            val wrapper = markup.firstOrNull { it.start <= start && it.end >= end }?.item
            val last = out.lastOrNull()
            if (last != null && last.end == start && last.style == style && last.link == link && last.markup == wrapper)
                out[out.lastIndex] = last.copy(end = end)
            else out.add(Run(start, end, style, link, wrapper))
        }
        return out
    }

    internal fun withoutMarkup(blocks: List<Block>): List<Block> = blocks.map { block ->
        if (block !is Block.Paragraph) block else {
            val text = block.text
            val builder = AnnotatedString.Builder(text.text)
            text.spanStyles.forEach { builder.addStyle(it.item, it.start, it.end) }
            text.getStringAnnotations(0, text.length).filter { it.tag != MARKUP_TAG }.forEach {
                builder.addStringAnnotation(it.tag, it.item, it.start, it.end)
            }
            Block.Paragraph(builder.toAnnotatedString())
        }
    }

    private fun encode(text: AnnotatedString): Encoded {
        val formats = ArrayList<Run>()
        var newline = 0
        val value = buildString {
            for (run in runs(text)) {
                val formatted = (run.style != SpanStyle() || run.link != null || run.markup != null) && text.text.substring(run.start, run.end).isNotBlank()
                val id = formats.size
                if (formatted) {
                    formats.add(run)
                    append("⟦SKRF").append(id).append("⟧")
                }
                for (ch in text.text.substring(run.start, run.end)) {
                    if (ch == '\n') append("⟦SKRN").append(newline++).append("⟧") else append(ch)
                }
                if (formatted) append("⟦SKR/F").append(id).append("⟧")
            }
        }
        return Encoded(value, formats)
    }

    fun texts(blocks: List<Block>, positions: List<Int>): List<String> = positions.map { i ->
        when (val b = blocks[i]) {
            is Block.Paragraph -> encode(b.text).text
            is Block.Heading -> encode(AnnotatedString(b.text)).text
            else -> ""
        }
    }

    private fun restore(original: AnnotatedString, translated: String): AnnotatedString? {
        val encoded = encode(original)
        if (!TranslationIntegrity.markersMatch(encoded.text, translated)) return null
        val builder = AnnotatedString.Builder()
        var start = 0
        var opened = 0
        var run: Run? = null
        for (marker in TranslationIntegrity.marker.findAll(translated)) {
            builder.append(translated.substring(start, marker.range.first))
            if (marker.groupValues[2] == "N") builder.append("\n")
            else if (marker.groupValues[1].isEmpty()) {
                run = encoded.formats.getOrNull(marker.groupValues[3].toIntOrNull() ?: return null) ?: return null
                opened = builder.length
            } else {
                val format = run ?: return null
                if (builder.length > opened) {
                    format.markup?.let { builder.addStringAnnotation(MARKUP_TAG, it, opened, builder.length) }
                    if (format.style != SpanStyle()) builder.addStyle(format.style, opened, builder.length)
                    format.link?.let { link ->
                        builder.addStringAnnotation(LINK_TAG, link, opened, builder.length)
                        builder.addLink(LinkAnnotation.Url(link), opened, builder.length)
                    }
                }
                run = null
            }
            start = marker.range.last + 1
        }
        builder.append(translated.substring(start))
        return builder.toAnnotatedString()
    }

    fun replace(block: Block, text: String): Block = when (block) {
        is Block.Paragraph -> restore(block.text, text)?.let { Block.Paragraph(it) } ?: block
        is Block.Heading -> restore(AnnotatedString(block.text), text)?.let { block.copy(text = it.text) } ?: block
        else -> block
    }

    /** Old records may still be read, but are never promoted to the confirmed cache. */
    internal fun applyLegacy(blocks: List<Block>, positions: List<Int>, texts: List<String?>): List<Block> {
        val out = blocks.toMutableList()
        positions.forEachIndexed { n, idx ->
            val text = texts.getOrNull(n) ?: return@forEachIndexed
            if (text.isBlank()) return@forEachIndexed
            out[idx] = when (val block = blocks[idx]) {
                is Block.Paragraph -> Block.Paragraph(AnnotatedString(text))
                is Block.Heading -> block.copy(text = text)
                else -> block
            }
        }
        return out
    }

    /** Untranslated or invalid values leave the original block in its original position. */
    fun apply(blocks: List<Block>, positions: List<Int>, texts: List<String?>): List<Block> {
        val out = blocks.toMutableList()
        positions.forEachIndexed { n, idx -> texts.getOrNull(n)?.takeIf { it.isNotBlank() }?.let { out[idx] = replace(blocks[idx], it) } }
        return out
    }
}
