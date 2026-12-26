package dev.sakura.app.data

import android.util.Base64
import android.util.Base64InputStream
import org.jsoup.Jsoup
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.ext.DefaultHandler2
import java.io.File
import java.io.InputStream
import java.io.Writer
import javax.xml.parsers.SAXParserFactory

/** Streams XML and base64 to disk, keeping at most one bounded chapter or image in memory. */
internal object Fb2Reader {
    data class Metadata(val title: String, val author: String, val summary: String, val cover: String?, val bookUuid: String? = null)
    private data class Fragment(val file: File, val title: String, val source: String)
    private class Section(val file: File, var output: Writer, var title: String = "", val id: String = "", val part: Int = 0) {
        var characters = 0
        var tags = 0
    }

    fun read(
        input: InputStream, directory: File,
        image: (String, ByteArray) -> String?,
        imageUrl: (String) -> String,
        chapter: (String, String) -> Unit,
    ): Metadata = readWithSources(input, directory, image, imageUrl) { title, html, _ -> chapter(title, html) }

    fun readWithSources(
        input: InputStream, directory: File,
        image: (String, ByteArray) -> String?,
        imageUrl: (String) -> String,
        chapter: (String, String, String) -> Unit,
    ): Metadata {
        val work = File(directory, "_fb2").apply { check(mkdirs()) }
        val sections = ArrayDeque<Section>()
        val fragments = mutableListOf<Fragment>()
        val images = hashMapOf<String, String>()
        val title = StringBuilder()
        val author = StringBuilder()
        val summary = StringBuilder()
        var coverRef: String? = null
        var binary: Writer? = null
        var binaryFile: File? = null
        var binaryId = ""
        var binaryChars = 0L
        var foundBook = false
        var metadataDepth = 0
        var field: String? = null
        var sectionTitleDepth = 0
        var elementDepth = 0
        var descriptionDepth = 0
        var documentInfoDepth = 0
        var documentIdDepth = 0
        var documentIdSeen = false
        var invalidDocumentId = false
        val documentId = StringBuilder()

        fun openSection(id: String = "", part: Int = 0): Section {
            val file = File.createTempFile("part-", ".html", work)
            return Section(file, file.bufferedWriter(), id = id, part = part)
        }
        fun finishPart(section: Section, reopen: Boolean) {
            section.output.close()
            if (section.characters > 0) {
                require(fragments.size < 20_000) { "Too many FB2 chapters" }
                val source = section.id.takeIf { it.isNotBlank() }?.let { "fb2:$it:${section.part}" }.orEmpty()
                fragments.add(Fragment(section.file, section.title, source))
            } else section.file.delete()
            if (reopen) {
                val next = openSection(section.id, section.part + if (section.characters > 0) 1 else 0)
                sections.removeLast()
                sections.addLast(next.apply { this.title = section.title })
            }
        }
        fun append(value: String) {
            val section = sections.lastOrNull() ?: return
            section.characters += value.length
            require(section.characters <= 4 * 1024 * 1024) { "FB2 paragraph is too large" }
            section.output.write(value)
        }
        fun escaped(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun ref(attributes: Attributes): String =
            (0 until attributes.length).firstNotNullOfOrNull { index ->
                attributes.getValue(index).takeIf { attributes.getLocalName(index) == "href" || attributes.getQName(index).substringAfter(':') == "href" }
            }.orEmpty().removePrefix("#")
        val tags = mapOf(
            "title" to "h2", "subtitle" to "h3", "emphasis" to "em", "strong" to "strong",
            "strikethrough" to "s", "v" to "p", "poem" to "blockquote", "stanza" to "div",
            "epigraph" to "blockquote", "cite" to "blockquote", "text-author" to "p",
            "p" to "p", "a" to "span", "sup" to "sup", "sub" to "sub", "code" to "code",
        )
        val handler = object : DefaultHandler2() {
            override fun startDTD(name: String?, publicId: String?, systemId: String?) {
                throw org.xml.sax.SAXException("FB2 document types are unsupported")
            }
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                val tag = localName.orEmpty().ifEmpty { qName.orEmpty().substringAfter(':') }.lowercase()
                val depth = ++elementDepth
                if (tag == "fictionbook") foundBook = true
                if (tag == "description" && depth == 2 && foundBook) descriptionDepth = depth
                if (tag == "document-info" && descriptionDepth > 0 && depth == descriptionDepth + 1) {
                    documentInfoDepth = depth
                }
                if (documentInfoDepth > 0) {
                    if (tag == "id" && depth == documentInfoDepth + 1) {
                        if (documentIdSeen) invalidDocumentId = true
                        documentIdSeen = true
                        documentIdDepth = depth
                    } else if (documentIdDepth > 0) invalidDocumentId = true
                    return
                }
                if (tag == "binary") {
                    binaryId = attributes.getValue("id").orEmpty()
                    binaryFile = File.createTempFile("binary-", ".txt", work)
                    binary = binaryFile!!.bufferedWriter(Charsets.US_ASCII)
                    binaryChars = 0
                    return
                }
                if (tag == "title-info") metadataDepth++
                if (metadataDepth > 0) {
                    when (tag) {
                        "book-title", "author", "annotation" -> field = tag
                        "image" -> coverRef = ref(attributes)
                    }
                    if (tag == "p" || tag.endsWith("-name")) {
                        val builder = if (field == "author") author else if (field == "annotation") summary else null
                        if (builder?.isNotEmpty() == true) builder.append(' ')
                    }
                    return
                }
                if (tag == "body" || tag == "section") {
                    sections.lastOrNull()?.let { finishPart(it, reopen = true) }
                    val id = attributes.getValue("id").orEmpty().take(4096)
                    sections.addLast(openSection(id))
                } else if (sections.isNotEmpty()) {
                    val section = sections.last()
                    when (tag) {
                        "image" -> append("<img data-fb2-ref=\"" + escaped(ref(attributes)) + "\">")
                        "empty-line" -> append("<br>")
                        else -> {
                            val htmlTag = tags[tag] ?: "span"
                            if (tag == "title") sectionTitleDepth++
                            append("<$htmlTag>")
                            section.tags++
                        }
                    }
                }
            }

            override fun characters(buffer: CharArray, start: Int, length: Int) {
                if (documentInfoDepth > 0) {
                    if (documentIdDepth > 0 && !invalidDocumentId) {
                        if (documentId.length + length > 128) invalidDocumentId = true
                        else documentId.append(buffer, start, length)
                    }
                    return
                }
                binary?.let {
                    binaryChars += length
                    require(binaryChars <= 28L * 1024 * 1024) { "FB2 illustration is too large" }
                    it.write(buffer, start, length)
                    return
                }
                if (metadataDepth > 0) {
                    val builder = when (field) { "book-title" -> title; "author" -> author; "annotation" -> summary; else -> null }
                    if (builder != null) {
                        require(builder.length + length <= 256 * 1024) { "FB2 metadata is too large" }
                        builder.append(buffer, start, length)
                    }
                } else if (sections.isNotEmpty()) {
                    val text = String(buffer, start, length)
                    if (sectionTitleDepth > 0) sections.last().title += text.take((4096 - sections.last().title.length).coerceAtLeast(0))
                    append(escaped(text))
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = localName.orEmpty().ifEmpty { qName.orEmpty().substringAfter(':') }.lowercase()
                val depth = elementDepth--
                if (documentInfoDepth > 0) {
                    if (depth == documentIdDepth) documentIdDepth = 0
                    if (depth == documentInfoDepth) documentInfoDepth = 0
                    return
                }
                if (depth == descriptionDepth) descriptionDepth = 0
                if (tag == "binary") {
                    binary?.close()
                    binary = null
                    val file = checkNotNull(binaryFile)
                    val data = Base64InputStream(file.inputStream(), Base64.DEFAULT).use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 20 * 1024 * 1024) { "FB2 illustration is too large" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    image(binaryId, data)?.let { images[binaryId] = it }
                    file.delete()
                    return
                }
                if (metadataDepth > 0) {
                    if (tag == field) field = null
                    if (tag == "title-info") metadataDepth--
                    return
                }
                if (tag == "body" || tag == "section") {
                    if (sections.isNotEmpty()) finishPart(sections.removeLast(), reopen = false)
                } else if (sections.isNotEmpty() && tag != "image" && tag != "empty-line") {
                    val section = sections.last()
                    append("</" + (tags[tag] ?: "span") + ">")
                    section.tags--
                    if (tag == "title") sectionTitleDepth--
                    if (section.characters >= 2 * 1024 * 1024 && section.tags == 0) finishPart(section, reopen = true)
                }
            }
        }
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            val reader = factory.newSAXParser().xmlReader
            reader.contentHandler = handler
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            reader.setEntityResolver { _, _ -> InputSource(java.io.StringReader("")) }
            reader.parse(InputSource(input))
            require(foundBook) { "Unsupported novel format" }
            for (fragment in fragments) {
                val document = Jsoup.parseBodyFragment(fragment.file.readText())
                for (element in document.select("img[data-fb2-ref]")) {
                    val stored = images[element.attr("data-fb2-ref")]
                    if (stored == null) element.remove()
                    else element.removeAttr("data-fb2-ref").attr("src", imageUrl(stored))
                }
                chapter(fragment.title.trim(), document.body().html(), fragment.source)
                fragment.file.delete()
            }
            return Metadata(
                title.toString().trim(), author.toString().trim(), summary.toString().trim(), images[coverRef],
                if (invalidDocumentId) null else LocalBookIdentity.canonical(documentId.toString()),
            )
        } finally {
            binary?.close()
            sections.forEach { runCatching { it.output.close() } }
            work.deleteRecursively()
        }
    }
}
