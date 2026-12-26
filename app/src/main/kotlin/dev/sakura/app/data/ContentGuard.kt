package dev.sakura.app.data

import dev.sakura.app.R
import dev.sakura.app.uiText
import dev.sakura.app.ui.reader.Block
import dev.sakura.plugin.NovelDetails
import dev.sakura.plugin.ChapterItem
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException

/** Reject clearly invalid responses, not legitimate edits or short chapters. */
internal object ContentGuard {
    private fun invalid(): Nothing = throw IOException(uiText(R.string.invalid_source_response))
    fun novel(value: NovelDetails, previous: NovelDetails? = null) {
        if (value.name.isBlank() || value.totalPages !in 1..MAX_CHAPTER_PAGES ||
            value.chapters.any { it.path.isBlank() } ||
            (previous?.chapters?.isNotEmpty() == true && value.chapters.isEmpty())) invalid()
    }
    fun page(page: List<ChapterItem>) {
        if (page.isEmpty() || page.any { it.path.isBlank() }) invalid()
    }
    fun chapter(html: String, blocks: List<Block>, document: Document? = null) {
        if (html.isBlank() || blocks.none {
            when (it) {
                is Block.Paragraph -> it.text.text.isNotBlank()
                is Block.Heading -> it.text.isNotBlank()
                is Block.Image -> it.url.isNotBlank()
                else -> false
            }
        }) invalid()
        val doc = document ?: Jsoup.parse(html)
        if (doc.selectFirst("form#challenge-form, #cf-challenge-running, #cf-please-wait, form#challenge-stage") != null) invalid()
        val title = doc.title().trim().lowercase(java.util.Locale.ROOT)
        if (title in errorTitles) invalid()
        if (title in loginTitles && doc.selectFirst("form input[type=password]") != null) invalid()
        if (html.length <= 512_000 && doc.body().text().trim().lowercase(java.util.Locale.ROOT) in errorBodies) invalid()
    }

    private const val MAX_CHAPTER_PAGES = 500
    private val errorTitles = setOf("just a moment...", "attention required! | cloudflare", "verify you are human",
        "access denied", "403 forbidden", "404 not found", "502 bad gateway", "503 service unavailable")
    private val loginTitles = setOf("login", "sign in", "log in", "авторизация", "вход")
    private val errorBodies = setOf("access denied", "403 forbidden", "404 not found", "502 bad gateway", "503 service unavailable", "too many requests")
}
