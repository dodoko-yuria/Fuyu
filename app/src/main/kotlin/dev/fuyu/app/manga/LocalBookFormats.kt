// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.fuyu.app.manga.pdf.PdfOutlineReader
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

internal enum class LocalKind { COMICS, PDF, EPUB }
internal enum class LocalFilter { ALL, BOOKS, COMICS }
internal fun acceptsLocalKind(filter: LocalFilter, kind: LocalKind?): Boolean = when (filter) {
    LocalFilter.ALL -> true
    LocalFilter.BOOKS -> kind == LocalKind.PDF || kind == LocalKind.EPUB
    LocalFilter.COMICS -> kind == LocalKind.COMICS
}
internal data class BookLink(val title: String, val page: Int, val fragment: String? = null)
internal data class LocalBook(val kind: LocalKind, val pages: List<String>, val outline: List<BookLink> = emptyList(),
    val title: String? = null, val cover: String? = null)

internal fun archiveLink(base: String, href: String): Pair<String, String?>? = runCatching {
    val reference = URI(href.trim().replace(" ", "%20"))
    if (reference.isAbsolute || reference.rawAuthority != null || reference.rawQuery != null) return null
    val resolved = URI("https", "book.invalid", "/$base", null).resolve(reference).normalize()
    val path = resolved.path.removePrefix("/")
    if (!safeArchivePath(path)) null else path to resolved.fragment
}.getOrNull()

private const val MAX_XML = 4 * 1024 * 1024

internal fun archiveBytes(file: File, path: String, limit: Int = 16 * 1024 * 1024): ByteArray {
    require(safeArchivePath(path))
    return LocalZipPool.read(file) { zip ->
        val entry = zip.getEntry(path) ?: throw IOException("Missing book resource")
        require(!entry.isDirectory && entry.size in 0..limit.toLong())
        zip.getInputStream(entry).use { input ->
            val output = java.io.ByteArrayOutputStream()
            copyLimited(input, output, limit.toLong()) { true }
            output.toByteArray()
        }
    }
}

private fun xml(file: File, path: String): Element {
    val raw = archiveBytes(file, path, MAX_XML).toString(Charsets.UTF_8)
    require(!raw.contains("<!ENTITY", ignoreCase = true))
    val clean = raw.replace(Regex("<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE), "")
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }
    return factory.newDocumentBuilder().apply {
        setEntityResolver { _, _ -> throw IOException("External XML entities are disabled") }
    }.parse(ByteArrayInputStream(clean.toByteArray())).documentElement
}

private fun Element.nodes(name: String): List<Element> {
    val list = getElementsByTagNameNS("*", name)
    return (0 until list.length).mapNotNull { list.item(it) as? Element }
}

internal fun readEpub(file: File): LocalBook {
    val container = xml(file, "META-INF/container.xml")
    val opf = container.nodes("rootfile").firstOrNull()?.getAttribute("full-path") ?: error("Missing EPUB package")
    require(safeArchivePath(opf))
    val root = xml(file, opf)
    val manifest = root.nodes("item").associateBy { it.getAttribute("id") }
    fun path(item: Element): String = archiveLink(opf, item.getAttribute("href"))?.first ?: error("Invalid EPUB path")
    val pages = root.nodes("itemref").filter { it.getAttribute("linear") != "no" }.map { ref ->
        path(manifest[ref.getAttribute("idref")] ?: error("Missing EPUB spine item"))
    }
    require(pages.isNotEmpty() && pages.size <= 5000 && pages.distinct().size == pages.size)
    val nav = manifest.values.find { "nav" in it.getAttribute("properties").split(Regex("\\s+")) }
    val ncx = manifest.values.find { it.getAttribute("media-type") == "application/x-dtbncx+xml" }
    val links = runCatching {
        when {
            nav != null -> {
                val navPath = path(nav)
                xml(file, navPath).nodes("a").mapNotNull { a ->
                    val target = archiveLink(navPath, a.getAttribute("href")) ?: return@mapNotNull null
                    val index = pages.indexOf(target.first)
                    val title = a.textContent.trim()
                    if (index < 0 || title.isEmpty()) null else BookLink(title, index, target.second)
                }
            }
            ncx != null -> {
                val ncxPath = path(ncx)
                xml(file, ncxPath).nodes("navPoint").mapNotNull { point ->
                    val title = point.nodes("text").firstOrNull()?.textContent?.trim().orEmpty()
                    val href = point.nodes("content").firstOrNull()?.getAttribute("src") ?: return@mapNotNull null
                    val target = archiveLink(ncxPath, href) ?: return@mapNotNull null
                    val index = pages.indexOf(target.first)
                    if (index < 0 || title.isEmpty()) null else BookLink(title, index, target.second)
                }
            }
            else -> emptyList()
        }
    }.getOrDefault(emptyList()).distinct()
    val coverId = root.nodes("meta").find { it.getAttribute("name") == "cover" }?.getAttribute("content")
    val cover = manifest.values.find { "cover-image" in it.getAttribute("properties").split(Regex("\\s+")) }
        ?: coverId?.let(manifest::get)
    return LocalBook(LocalKind.EPUB, pages, links, root.nodes("title").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() },
        cover?.let { runCatching { path(it) }.getOrNull() })
}

internal fun readPdf(file: File): LocalBook {
    val count = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { it.pageCount }
        }
    } catch (e: SecurityException) { throw IOException("Protected PDF", e) }
    require(count in 1..5000) { "Invalid PDF page count" }
    val outline = PdfOutlineReader.read(file)
    return LocalBook(LocalKind.PDF, (0 until count).map(Int::toString),
        outline?.entries.orEmpty().filter { it.page in 0 until count }.map { BookLink(it.title, it.page) }, outline?.title)
}

private val pdfDecoders = java.util.concurrent.Semaphore(2, true)

internal fun renderPdf(file: File, page: Int, target: File) {
    pdfDecoders.acquire()
    try { renderPdfPage(file, page, target) } finally { pdfDecoders.release() }
}

private fun renderPdfPage(file: File, page: Int, target: File) {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            require(page in 0 until renderer.pageCount)
            renderer.openPage(page).use { p ->
                val scale = minOf(2048f / p.width.coerceAtLeast(1), 4096f / p.height.coerceAtLeast(1))
                val bitmap = Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1),
                    (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally { bitmap.recycle() }
            }
        }
    }
}

internal fun placeholderBookCover(title: String, target: File) {
    val bitmap = Bitmap.createBitmap(256, 384, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff263550.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f }
        title.take(45).chunked(17).forEachIndexed { index, text -> canvas.drawText(text, 16f, 60f + index * 30, paint) }
        target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 90, it)) }
    } finally { bitmap.recycle() }
}

internal fun LocalBook.indexJson(title: String): JSONObject = JSONObject()
    .put("title", title).put("kind", kind.name).put("pages", JSONArray(pages))
    .put("outline", JSONArray().apply {
        outline.forEach { link -> put(JSONObject().put("title", link.title).put("page", link.page).put("fragment", link.fragment)) }
    })
