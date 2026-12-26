package dev.sakura.app.ui.reader

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import dev.sakura.app.data.TranslationBlocks
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

sealed interface Block {
    data class Paragraph(val text: AnnotatedString) : Block
    data class Heading(val text: String, val level: Int) : Block
    data class Image(val url: String) : Block
    data object Divider : Block
}

/** HTML главы -> список блоков для LazyColumn (абзацы с жирным/курсивом, заголовки, картинки). */
object HtmlBlocks {
    private val WS = Regex("\\s+")
    private val BLOCK_TAGS = setOf(
        "p", "div", "li", "ul", "ol", "blockquote", "section", "article", "table", "tr", "td", "th",
        "pre", "figure", "figcaption", "header", "footer", "center", "dl", "dt", "dd",
    )
    private val SKIP_TAGS = setOf("script", "style", "head", "noscript")
    private val nativeCss = setOf("font-weight", "font-style", "text-decoration")
    private val boldTags = setOf("b", "strong")
    private val italicTags = setOf("i", "em", "cite")
    private val underlineTags = setOf("u", "ins")
    private val strikeTags = setOf("s", "strike", "del")
    private val imageAttributes = listOf("data-src", "data-lazy-src", "src")
    private val unstyled = SpanStyle()

    private fun css(el: Element): Map<String, String> {
        val style = el.attr("style")
        if (style.isEmpty()) return emptyMap()
        return style.split(';').mapNotNull { rule ->
            if (':' !in rule) null else rule.substringBefore(':').trim().lowercase() to rule.substringAfter(':').trim().lowercase().removeSuffix("!important").trim()
        }.toMap()
    }

    private fun spanStyle(el: Element): SpanStyle {
        val tag = el.normalName()
        val css = css(el)
        val weight = when (val v = css["font-weight"]) {
            "bold", "bolder" -> FontWeight.Bold
            "normal", "lighter" -> FontWeight.Normal
            else -> v?.toIntOrNull()?.takeIf { it in 1..1000 }?.let { FontWeight(it) }
                ?: if (tag in boldTags) FontWeight.Bold else null
        }
        val italic = when (css["font-style"]) {
            "italic", "oblique" -> FontStyle.Italic
            "normal" -> FontStyle.Normal
            else -> if (tag in italicTags) FontStyle.Italic else null
        }
        val deco = css["text-decoration"].orEmpty()
        val underline = "underline" in deco || tag in underlineTags
        val strike = "line-through" in deco || tag in strikeTags
        val decoration = when {
            deco == "none" -> TextDecoration.None
            underline && strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            underline -> TextDecoration.Underline
            strike -> TextDecoration.LineThrough
            else -> null
        }
        if (weight == null && italic == null && decoration == null) return unstyled
        return SpanStyle(fontWeight = weight, fontStyle = italic, textDecoration = decoration)
    }

    fun parse(html: String, baseUrl: String, splitLineBreaks: Boolean = false, preserveWhitespace: Boolean = true): List<Block> {
        android.os.Trace.beginSection("Sakura/HtmlBlocks.parse")
        try {
        // Обычный текст без разметки: абзацы по переводам строк.
        if (!html.contains('<')) {
            // Сущности (&amp;, &quot;, &#8217; ...) в «простом тексте» тоже встречаются — раскрываем, как это сделал бы HTML.
            return html.splitToSequence('\n').mapNotNull {
                Parser.unescapeEntities(it, false).trim().takeIf(String::isNotEmpty)?.let { text -> Block.Paragraph(AnnotatedString(text)) }
            }.toList()
        }
        val body = Jsoup.parseBodyFragment(html, baseUrl).body()
        val w = Walker(splitLineBreaks, preserveWhitespace)
        w.children(body)
        w.flush()
        return w.out
        } finally { android.os.Trace.endSection() }
    }

    /** The existing native walker defines the index space of all saved translations. */
    internal fun translatedFragment(html: String, baseUrl: String, original: List<Block>, translated: List<Block>?): String {
        if (!html.contains('<')) {
            val body = Jsoup.parseBodyFragment("").body()
            (translated ?: original).forEachIndexed { index, block ->
                when (block) {
                    is Block.Paragraph -> appendAnnotated(body.appendElement("p").attr("data-sakura-block", index.toString()), block.text)
                    is Block.Heading -> body.appendElement("h${block.level}").attr("data-sakura-block", index.toString()).text(block.text)
                    is Block.Image -> body.appendElement("img").attr("src", block.url)
                    Block.Divider -> body.appendElement("hr")
                }
            }
            return body.html()
        }
        val body = Jsoup.parseBodyFragment(html, baseUrl).body()
        body.select("[data-sakura-block]").forEach { it.removeAttr("data-sakura-block") }
        if (translated == null || translated.size == original.size) {
            val edits = mutableListOf<() -> Unit>()
            val walker = Walker { index, nodes, heading ->
                val before = original.getOrNull(index)
                val after = (translated ?: original).getOrNull(index)
                when {
                    before is Block.Paragraph && after is Block.Paragraph && nodes.isNotEmpty() -> {
                        val parent = (nodes.first().parent() as? Element)?.let { first ->
                            generateSequence(first) { it.parent() }.firstOrNull { it.normalName() in BLOCK_TAGS }
                        }
                        val safe = parent != null && nodes.all { node -> generateSequence<Node>(node) { it.parent() }.any { it === parent } } &&
                            parent.children().none { it.normalName() in BLOCK_TAGS || it.normalName() in setOf("img", "hr") } &&
                            parent.select("img, hr, table, svg").isEmpty() &&
                            parent.wholeText().filterNot(Char::isWhitespace) == before.text.text.filterNot(Char::isWhitespace)
                        if (safe) edits += {
                            parent.attr("data-sakura-block", index.toString())
                            if (before.text != after.text) { parent.empty(); appendAnnotated(parent, after.text) }
                        } else edits += {
                            val replacement = Element("span").attr("data-sakura-block", index.toString()).attr("style", "font-weight:normal;font-style:normal;text-decoration:none")
                            appendAnnotated(replacement, after.text)
                            val inlineParent = generateSequence<Node>(nodes.first()) { it.parent() }
                                .takeWhile { it !== parent }.lastOrNull()
                            val anchor = (inlineParent as? Element)?.takeIf {
                                it.select("img,hr").isEmpty() && it.text().filterNot(Char::isWhitespace) == before.text.text.filterNot(Char::isWhitespace)
                            } ?: nodes.first()
                            anchor.before(replacement)
                            nodes.forEach { it.text("") }
                        }
                    }
                    before is Block.Heading && after is Block.Heading && heading != null -> {
                        edits += { heading.attr("data-sakura-block", index.toString()).text(after.text) }
                    }
                }
            }
            walker.children(body)
            walker.flush()
            // Apply only if the same parser reproduced the original index space exactly.
            if (walker.out == original) edits.forEach { it() }
        }
        return body.html()
    }

    private fun appendAnnotated(parent: Element, text: AnnotatedString) {
        var wrappers = emptyList<Pair<String, Element>>()
        for (run in TranslationBlocks.runs(text)) {
            val desired = run.markup?.split('/').orEmpty()
            val common = wrappers.zip(desired).takeWhile { (entry, token) -> entry.first == token }.size
            wrappers = wrappers.take(common)
            for (token in desired.drop(common)) {
                val tag = token.substringBefore(':')
                if (tag !in TranslationBlocks.INLINE_TAGS) continue
                val container = wrappers.lastOrNull()?.second ?: parent
                val element = container.appendElement(tag)
                token.split(':', limit = 3).getOrNull(2)?.let { encoded ->
                    runCatching {
                        val attributes = org.json.JSONObject(java.util.Base64.getUrlDecoder().decode(encoded).toString(Charsets.UTF_8))
                        for (name in attributes.keys()) {
                            if (name in TranslationBlocks.INLINE_ATTRIBUTES) element.attr(name, attributes.getString(name))
                        }
                    }
                }
                wrappers = wrappers + (token to element)
            }
            val container = wrappers.lastOrNull()?.second ?: parent
            val part = text.text.substring(run.start, run.end)
            val css = buildList {
                run.style.fontWeight?.let { add("font-weight:${it.weight}") }
                if (run.style.fontStyle == FontStyle.Italic) add("font-style:italic")
                val decoration = run.style.textDecoration
                if (decoration != null) {
                    val values = buildList {
                        if (decoration.contains(TextDecoration.Underline)) add("underline")
                        if (decoration.contains(TextDecoration.LineThrough)) add("line-through")
                    }
                    if (values.isNotEmpty()) add("text-decoration:${values.joinToString(" ")}")
                }
            }
            val linked = if (run.link == null) container else {
                val existing = wrappers.lastOrNull { it.second.normalName() == "a" }?.second
                if (existing != null) {
                    existing.attr("href", run.link)
                    container
                } else container.appendElement("a").attr("href", run.link)
            }
            val node = if (css.isEmpty()) linked else linked.appendElement("span").attr("style", css.joinToString(";"))
            part.split('\n').forEachIndexed { i, line ->
                if (i > 0) node.appendElement("br")
                if (line.isNotEmpty()) node.appendText(line)
            }
        }
    }

    /** Native supports the usual inline styles, headings, paragraphs and images. */
    internal fun requiresWebView(doc: Document): Boolean {
        return doc.selectFirst("table, ruby, pre, code, ol, ul, dl, blockquote, sup, sub, details, math, svg, [align], style") != null ||
            doc.select("[style]").any { el -> css(el).keys.any { it !in nativeCss } }
    }

    private class Walker(
        private val splitLineBreaks: Boolean = false,
        private val preserveWhitespace: Boolean = true,
        private val onTextBlock: ((Int, List<TextNode>, Element?) -> Unit)? = null,
    ) {
        val out = ArrayList<Block>()
        private var sb = AnnotatedString.Builder()
        private var endsWithSpace = false
        private var inherited = unstyled
        private var preformatted = false
        private var link: String? = null
        private var markup = emptyList<String>()
        private var nextMarkup = 0
        private val textNodes = onTextBlock?.let { mutableListOf<TextNode>() }

        fun flush() {
            if (sb.length == 0) return
            val a = sb.toAnnotatedString()
            sb = AnnotatedString.Builder()
            endsWithSpace = false
            val nodes = textNodes?.toList()
            textNodes?.clear()
            val t = a.text
            if (t.isBlank()) return
            val start = if (preformatted) 0 else t.indexOfFirst { !it.isWhitespace() }
            val end = if (preformatted) t.length else t.indexOfLast { !it.isWhitespace() } + 1
            if (nodes != null) onTextBlock?.invoke(out.size, nodes, null)
            out += Block.Paragraph(a.subSequence(start, end))
        }

        fun children(el: Element) {
            for (n in el.childNodes()) node(n)
        }

        private fun node(n: Node) {
            when (n) {
                is TextNode -> appendText(n)
                is Element -> element(n)
                else -> Unit
            }
        }

        private fun appendText(node: TextNode) {
            var t = if (preformatted) node.wholeText else node.wholeText.replace(WS, " ")
            if (t.isEmpty()) return
            // Пробелы схлопываем и на стыке узлов: "слово " + " слово" давали двойной пробел.
            if (!preformatted && (sb.length == 0 || endsWithSpace)) t = t.trimStart()
            if (t.isEmpty()) return
            textNodes?.add(node)
            val start = sb.length
            sb.append(t)
            if (markup.isNotEmpty()) sb.addStringAnnotation(TranslationBlocks.MARKUP_TAG, markup.joinToString("/"), start, sb.length)
            if (inherited != unstyled) sb.addStyle(inherited, start, sb.length)
            link?.let { url ->
                sb.addStringAnnotation(TranslationBlocks.LINK_TAG, url, start, sb.length)
                sb.addLink(LinkAnnotation.Url(url), start, sb.length)
            }
            endsWithSpace = t.last() == ' '
        }

        private fun element(el: Element) {
            val tag = el.normalName()
            if (tag in SKIP_TAGS) return
            val previous = inherited
            val previousWhitespace = preformatted
            val previousLink = link
            val previousMarkup = markup
            if (tag in TranslationBlocks.INLINE_TAGS) {
                val attributes = org.json.JSONObject()
                for (name in TranslationBlocks.INLINE_ATTRIBUTES) if (el.hasAttr(name)) attributes.put(name, el.attr(name))
                val encoded = if (attributes.length() == 0) "" else ":" +
                    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(attributes.toString().toByteArray(Charsets.UTF_8))
                markup = markup + ("$tag:" + nextMarkup++ + encoded)
            }
            if (tag == "a") link = el.absUrl("href").ifEmpty { el.attr("href") }
                .takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            val style = spanStyle(el)
            if (style !== unstyled) inherited = inherited.merge(style)
            try {
            when {
                tag == "br" -> if (splitLineBreaks) flush() else {
                    if (sb.length > 0) sb.append("\n")
                    endsWithSpace = true
                }
                tag == "hr" -> { flush(); out += Block.Divider }
                tag == "img" -> {
                    flush()
                    imageUrl(el)?.let { out += Block.Image(it) }
                }
                tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                    flush()
                    val t = el.text().trim()
                    if (t.isNotEmpty()) {
                        onTextBlock?.invoke(out.size, emptyList(), el)
                        out += Block.Heading(t, tag[1] - '0')
                    }
                }
                tag in BLOCK_TAGS -> {
                    flush()
                    if (tag == "pre" && preserveWhitespace) preformatted = true
                    children(el)
                    flush()
                }
                else -> children(el)
            }
            } finally { inherited = previous; link = previousLink; markup = previousMarkup; preformatted = previousWhitespace }
        }

        private fun imageUrl(el: Element): String? {
            for (attr in imageAttributes) {
                val u = el.absUrl(attr).ifEmpty { el.attr(attr) }
                if (u.startsWith("http")) return u
            }
            return null
        }
    }
}
