package dev.sakura.app.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.app.data.ReaderPrefs
import dev.sakura.app.data.TranslationBlocks
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ReaderMarkupAndroidTest {
    private val style = ReaderTextStyle(1.5f, 12f, "left", false, false, false, false)

    @Test fun keepsRubyAndSuperscriptAttachedToTranslatedRuns() {
        val html = "<table><tr><td><ruby>Cat<rt>Reading</rt></ruby> x<sup>2</sup> <em>word</em></td></tr></table>"
        val blocks = HtmlBlocks.parse(html, "https://example.org")
        val positions = TranslationBlocks.positions(blocks)
        val translated = TranslationBlocks.texts(blocks, positions).map {
            it.replace("Cat", "Кот").replace("Reading", "Чтение").replace("word", "слово")
        }
        val output = HtmlBlocks.translatedFragment(html, "https://example.org", blocks,
            TranslationBlocks.apply(blocks, positions, translated))
        val document = Jsoup.parseBodyFragment(output)
        assertEquals(1, document.select("ruby").size)
        assertEquals("Кот", document.selectFirst("ruby")!!.ownText())
        assertEquals("Чтение", document.selectFirst("ruby > rt")!!.text())
        assertEquals("2", document.selectFirst("sup")!!.text())
        assertEquals(1, document.select("table td").size)
    }

    @Test fun preservesInlineStylesAndPreformattedLineBreaks() {
        val html = "<p><span style='color:#990000;font-size:120%'>Word</span></p><pre><code>  first\n    second</code></pre>"
        val blocks = HtmlBlocks.parse(html, "https://example.org")
        val positions = TranslationBlocks.positions(blocks)
        val texts = TranslationBlocks.texts(blocks, positions)
        assertTrue(texts.last().contains("⟦SKRN0⟧"))
        val translated = texts.map { it.replace("Word", "Слово").replace("first", "первый").replace("second", "второй") }
        val output = HtmlBlocks.translatedFragment(html, "https://example.org", blocks,
            TranslationBlocks.apply(blocks, positions, translated))
        val document = Jsoup.parseBodyFragment(output)
        assertTrue(document.select("p [style]").any { "color:#990000" in it.attr("style") })
        assertTrue(document.selectFirst("pre code")!!.wholeText().startsWith("  первый"))
        assertTrue(document.selectFirst("pre code")!!.html().contains("<br>"))
    }

    @Test fun changingStyleKeepsTheDocumentAndScrollProgress() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val html = (1..80).joinToString("") { "<p>Paragraph $it. " + "Reader text. ".repeat(20) + "</p>" }
        val state = ReaderState(blocks = HtmlBlocks.parse(html, "https://example.org"), rawHtml = html,
            baseUrl = "https://example.org", loading = false)
        val prepared = prepareWebContent(state)
        val font = java.io.File(instrumentation.targetContext.cacheDir, "web-font-" + java.util.UUID.randomUUID() + ".ttf")
        java.io.File("/system/fonts/Roboto-Regular.ttf").copyTo(font)
        fun document(size: Float, color: Color, family: String) = buildWebDocument(state, size, family,
            16f, 0f, style, color, Color.Black, prepared = prepared)
        val before = document(18f, Color.White, ReaderPrefs.FONT_SERIF)
        val after = document(26f, Color.Yellow, font.path)
        val activity = instrumentation.startActivitySync(
            android.content.Intent(instrumentation.targetContext, dev.sakura.app.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val loaded = CountDownLatch(1)
        var view: ChapterWebView? = null
        val client = OkHttpClient()
        try {
            instrumentation.runOnMainSync {
                view = ChapterWebView(instrumentation.targetContext).also {
                    activity.setContentView(it)
                    it.onProgress = { _, _ -> loaded.countDown() }
                    it.update(before, emptyMap(), emptyMap(), client, 0f)
                }
            }
            assertTrue("WebView did not load", loaded.await(45, TimeUnit.SECONDS))
            val updated = CountDownLatch(1)
            var initialUrl: String? = null
            var progress = -1f
            instrumentation.runOnMainSync {
                initialUrl = view!!.url
                view!!.seek(0.35f)
                view!!.onProgress = { value, _ ->
                    progress = value
                    if (kotlin.math.abs(value - 0.35f) < 0.02f) view!!.evaluateJavascript("document.fonts.status + ':' + document.fonts.check('26px Sakura')") { status ->
                        if (status == "\"loaded:true\"") updated.countDown()
                    }
                }
                view!!.update(after, emptyMap(), emptyMap(), client, 0f)
            }
            assertTrue("Style update did not finish", updated.await(15, TimeUnit.SECONDS))
            val inspected = CountDownLatch(1)
            var color = ""
            instrumentation.runOnMainSync {
                assertEquals(initialUrl, view!!.url)
                view!!.evaluateJavascript("getComputedStyle(document.body).color") { value -> color = value; inspected.countDown() }
            }
            assertTrue(inspected.await(15, TimeUnit.SECONDS))
            assertTrue(color.contains("255, 255, 0"))
            assertEquals(0.35f, progress, 0.02f)
        } finally {
            instrumentation.runOnMainSync { view?.destroy(); activity.finish() }
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            font.delete()
        }
    }

    @Test fun patchesTranslationWithoutNavigatingOrReloadingTheDocument() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val html = "<p>Hello</p><p>" + "Second paragraph. ".repeat(300) + "</p>"
        val blocks = HtmlBlocks.parse(html, "https://example.org")
        val state = ReaderState(blocks = blocks, rawHtml = html, baseUrl = "https://example.org", loading = false)
        fun document(value: ReaderState) = buildWebDocument(value, 18f, ReaderPrefs.FONT_SERIF, 16f, 0f, style, Color.Black, Color.White)
        val before = document(state)
        val positions = TranslationBlocks.positions(blocks)
        val translated = TranslationBlocks.apply(blocks, positions, listOf("Здравствуйте", "Второй абзац"))
        val after = document(state.copy(translated = translated, showTranslation = true))
        assertEquals(before.shell, after.shell)
        assertNotEquals(before.blocks, after.blocks)
        val activity = instrumentation.startActivitySync(
            android.content.Intent(instrumentation.targetContext, dev.sakura.app.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        var view: ChapterWebView? = null
        val loaded = CountDownLatch(1)
        var initialUrl: String? = null
        try {
            instrumentation.runOnMainSync {
                view = ChapterWebView(instrumentation.targetContext).also {
                    assertFalse(it.isVerticalScrollBarEnabled)
                    assertFalse(it.isHorizontalScrollBarEnabled)
                    activity.setContentView(it)
                    it.onProgress = { _, _ -> loaded.countDown() }
                    it.update(before, emptyMap(), emptyMap(), OkHttpClient(), 0f)
                }
            }
            assertTrue("WebView did not load", loaded.await(45, TimeUnit.SECONDS))
            val patched = CountDownLatch(1)
            var text = ""
            instrumentation.runOnMainSync {
                assertTrue("Hiding the scrollbar must retain vertical scrolling", view!!.canScrollVertically(1))
                view!!.scrollTo(0, 100)
                assertTrue(view!!.scrollY > 0)
                initialUrl = view!!.url
                view!!.update(after, emptyMap(), emptyMap(), OkHttpClient(), 0f)
                view!!.evaluateJavascript("document.body.innerText") { value -> text = value; patched.countDown() }
            }
            assertTrue(patched.await(15, TimeUnit.SECONDS))
            assertTrue(text.contains("Здравствуйте"))
            instrumentation.runOnMainSync { assertEquals(initialUrl, view!!.url) }
        } finally { instrumentation.runOnMainSync { view?.destroy(); activity.finish() } }
    }
}
