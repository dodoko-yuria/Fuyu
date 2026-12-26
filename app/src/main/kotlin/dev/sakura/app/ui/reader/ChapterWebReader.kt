package dev.sakura.app.ui.reader

import android.content.Context
import android.graphics.Color as AndroidColor
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import dev.sakura.app.data.ReaderPrefs
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.util.Locale
import kotlin.math.roundToInt

private const val READER_ORIGIN = "https://sakura.reader.invalid/"

/** A document contains only sanitized chapter markup, never the site's executable page. */
internal data class ChapterWebDocument(val html: String, val images: Map<String, String>, val fontFile: String?, val script: String = "", val paged: Boolean = false, val shell: String = "", val blocks: Map<String, String> = emptyMap(), val style: String = "")

internal data class ChapterWebContent(val html: String, val skeleton: String, val images: Map<String, String>, val blocks: Map<String, String>)

internal fun prepareWebContent(state: ReaderState): ChapterWebContent {
    val translated = state.translated.takeIf { state.showTranslation }
    val fragment = HtmlBlocks.translatedFragment(state.rawHtml, state.baseUrl, state.blocks, translated)
    val source = Jsoup.parseBodyFragment(fragment, state.baseUrl)
    // Resolve lazy image URLs before sanitizing; no direct external resource loads in WebView.
    for (img in source.select("img")) {
        val url = listOf("data-src", "data-lazy-src", "src").firstNotNullOfOrNull { attr ->
            img.absUrl(attr).takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }
        if (url == null) img.removeAttr("src") else img.attr("src", url)
    }
    val safe = Safelist.relaxed()
        .addTags("ruby", "rt", "rp", "sup", "sub", "s", "strike", "del", "ins", "center", "figure", "figcaption", "details", "summary", "section", "article", "span", "wbr", "caption", "thead", "tbody", "tfoot", "colgroup", "col")
        .addTags(*dev.sakura.app.data.TranslationBlocks.INLINE_TAGS.toTypedArray())
        .addAttributes(":all", "style", "align", "dir", "lang", "title", "data-sakura-block")
        .addAttributes("td", "rowspan", "colspan").addAttributes("th", "rowspan", "colspan")
        .removeAttributes("a", "href")
        .removeAttributes("img", "width", "height")
    val doc = org.jsoup.safety.Cleaner(safe).clean(source)
    val permittedStyles = setOf("font-weight", "font-style", "text-decoration", "color", "background-color", "font-size", "text-align", "white-space", "vertical-align", "text-indent", "direction", "border", "border-width", "border-style", "border-collapse", "padding", "margin")
    val allowedStyleValue = Regex("[a-zA-Z0-9 .%#,+-]{1,80}")
    doc.select("[style]").forEach { el ->
        val value = el.attr("style").split(';').mapNotNull { rule ->
            val key = rule.substringBefore(':').trim().lowercase(Locale.ROOT)
            val v = rule.substringAfter(':', "").trim()
            if (key in permittedStyles && v.matches(allowedStyleValue)) "$key:$v" else null
        }.joinToString(";")
        if (value.isBlank()) el.removeAttr("style") else el.attr("style", value)
    }
    val images = linkedMapOf<String, String>()
    doc.select("img[src]").forEachIndexed { index, image ->
        val url = image.absUrl("src")
        if (url.startsWith("http://") || url.startsWith("https://")) {
            // A URL fingerprint prevents stale image cache hits when switching chapters.
            val key = "${READER_ORIGIN}image/$index/${url.hashCode()}"
            images[key] = url
            image.attr("src", key)
        } else image.removeAttr("src")
    }
    val blocks = doc.select("[data-sakura-block]").associate { it.attr("data-sakura-block") to it.html() }
    val skeleton = doc.body().clone()
    skeleton.select("[data-sakura-block]").forEach { it.empty() }
    return ChapterWebContent(doc.body().html(), skeleton.html(), images, blocks)
}

internal fun buildWebDocument(
    state: ReaderState, fontSize: Float, fontId: String, margin: Float, top: Float,
    ts: ReaderTextStyle, foreground: Color, background: Color, customCss: String = "", customJs: String = "", paged: Boolean = false,
    prepared: ChapterWebContent = prepareWebContent(state),
): ChapterWebDocument {
    android.os.Trace.beginSection("Sakura/Reader.buildWebDocument")
    try {
    val fontFile = fontId.takeIf { it != ReaderPrefs.FONT_SANS && it != ReaderPrefs.FONT_SERIF && File(it).isFile }
    val fontUrl = "${READER_ORIGIN}font/${fontFile?.hashCode()}"
    val fontRule = if (fontFile != null) "@font-face{font-family:Sakura;src:url('$fontUrl');}" else ""
    val family = when { fontFile != null -> "Sakura,serif"; fontId == ReaderPrefs.FONT_SANS -> "sans-serif"; else -> "serif" }
    fun Color.css(): String = String.format(Locale.ROOT, "#%06X", toArgb() and 0xffffff)
    val alignment = ts.align.takeIf { it in setOf("left", "center", "right", "justify") }?.let { "text-align:$it!important;" }.orEmpty()
    val css = """$fontRule
        *{scrollbar-width:none!important;}
        *::-webkit-scrollbar{display:none!important;width:0!important;height:0!important;}
        html{background:${background.css()};color:${foreground.css()};overflow-wrap:anywhere;}
        body{margin:${top.coerceAtLeast(0f)}px ${margin.coerceIn(0f,80f)}px 0;font-family:$family;font-size:${fontSize.coerceIn(10f,60f)}px;line-height:${ts.lineMul};
        ${if (ts.bold) "font-weight:bold;" else "font-weight:${ts.weight};"}letter-spacing:${ts.letterSpacing}px;${if (ts.italic) "font-style:italic;" else ""}${if (ts.shadow) "text-shadow:1px 1px 2px #555;" else ""}}
        p{margin:${ts.gap / 2f}px 0;${if (ts.indent) "text-indent:1.6em;" else ""}$alignment}
        div,li,blockquote{$alignment} img{max-width:100%;height:auto;display:block;margin:8px auto;}
        table{max-width:100%;border-collapse:collapse;table-layout:auto;}td,th{border:1px solid currentColor;padding:4px;}
        pre{white-space:pre-wrap;overflow-wrap:anywhere;}hr{border:0;border-top:1px solid currentColor;opacity:.35;}
        a{color:inherit;} h1,h2,h3,h4,h5,h6{line-height:1.25;}
    """.trimIndent()
    val side = margin.coerceIn(0f, 80f)
    val inset = top.coerceAtLeast(0f)
    // CSS multi-column fragmentation lays out lines and images before navigation.
    val pageCss = if (paged) """
        html {width:100%!important;height:100%!important;overflow-x:auto!important;overflow-y:hidden!important;scrollbar-width:none;}
        body {box-sizing:border-box!important;width:__SAKURA_VIEW_WIDTH__px!important;height:__SAKURA_VIEW_HEIGHT__px!important;
          margin:0!important;padding:0!important;overflow:visible!important;}
        #sakura-pages {box-sizing:border-box!important;width:max(1px,calc(__SAKURA_VIEW_WIDTH__px - ${2 * side}px))!important;
          height:max(1px,calc(__SAKURA_VIEW_HEIGHT__px - ${inset + 12f}px))!important;
          margin:0 ${side}px!important;position:relative;top:${inset}px;
          column-count:1!important;column-gap:${2 * side}px!important;column-fill:auto!important;
          overflow:visible!important;}
        img {max-width:100%!important;max-height:max(1px,calc(__SAKURA_VIEW_HEIGHT__px - ${inset + 32f}px))!important;object-fit:contain;break-inside:avoid;}
        figure {max-width:100%;} p,li {orphans:1;widows:1;} h1,h2,h3,h4,h5,h6 {break-after:avoid;}
        table,pre {max-width:100%!important;overflow-wrap:anywhere!important;} td,th {overflow-wrap:anywhere!important;}
        ::-webkit-scrollbar {display:none;}
    """.trimIndent() else ""
    val styles = "$css\n${customCss.replace("<", "\\3c ")}\n$pageCss"
    fun page(body: String, style: String = styles) = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https://sakura.reader.invalid; font-src https://sakura.reader.invalid; style-src 'unsafe-inline';"><style id="sakura-reader-style">$style</style></head><body>${if (paged) "<div id=\"sakura-pages\">" + body + "</div>" else body}</body></html>"""
    return ChapterWebDocument(page(prepared.html), prepared.images, fontFile, customJs, paged, page(prepared.skeleton, ""), prepared.blocks, styles)
    } finally { android.os.Trace.endSection() }
}

/** WebView only renders chapter content; Sakura still owns the controls and navigation. */
internal class ChapterWebView(context: Context) : WebView(context) {
    @Volatile private var document: ChapterWebDocument? = null
    @Volatile private var localImages: Map<String, String> = emptyMap()
    @Volatile private var imageHeaders: Map<String, String> = emptyMap()
    @Volatile private var client: OkHttpClient? = null
    private var generation = 0
    private var styleAnchor: Float? = null
    private var expectedPage = ""
    private var ready = false
    private var pendingProgress = 0f
    private var renderedWidth = 0
    private var renderedHeight = 0
    private var pageAnimator: android.animation.ValueAnimator? = null
    private var pageTarget = 0

    private fun stopPageAnimation(snap: Boolean = false) {
        val running = pageAnimator ?: return
        pageAnimator = null
        running.cancel()
        if (snap && ready && paged) {
            scrollTo(pageTarget.coerceIn(0, range()), 0)
            report()
        }
    }
    var onProgress: (Float, Boolean) -> Unit = { _, _ -> }
    var onTap: (Float, Float) -> Unit = { _, _ -> }
    private val paged: Boolean get() = document?.paged == true
    var onPage: (Int) -> Unit = {}
    var onTouch: () -> Unit = {}
    var onImage: (String) -> Unit = {}

    init {
        setBackgroundColor(AndroidColor.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.javaScriptEnabled = false
        settings.domStorageEnabled = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.defaultTextEncodingName = "UTF-8"

        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                val d = document ?: return blocked()
                if (url == "${READER_ORIGIN}font/${d.fontFile?.hashCode()}" && d.fontFile != null) {
                    return runCatching { WebResourceResponse("font/ttf", null, File(d.fontFile).inputStream()) }.getOrElse { blocked() }
                }
                val source = d.images[url] ?: return blocked()
                val local = localImages[source]?.let(::File)?.takeIf { it.isFile }
                if (local != null) return runCatching { WebResourceResponse(imageType(local), null, local.inputStream()) }.getOrElse { blocked() }
                return runCatching {
                    val req = Request.Builder().url(source).apply { imageHeaders.forEach { (name, value) -> header(name, value) } }.build()
                    val response = client?.newCall(req)?.execute() ?: return blocked()
                    val body = response.body
                    if (!response.isSuccessful || body == null) { response.close(); return blocked() }
                    val type = body.contentType()?.let { "${it.type}/${it.subtype}" }
                    if (type != null && !type.startsWith("image/") && type != "application/octet-stream") { response.close(); return blocked() }
                    val stream = object : FilterInputStream(body.byteStream()) {
                        override fun close() { try { super.close() } finally { response.close() } }
                    }
                    WebResourceResponse(type ?: "image/*", null, stream)
                }.getOrElse { blocked() }
            }
            override fun onPageFinished(view: WebView, url: String?) {
                if (url != expectedPage) return
                val current = generation
                val script = document?.script.orEmpty()
                if (script.isNotBlank()) evaluateJavascript(script) { if (current == generation) finishRendering(current) }
                else finishRendering(current)
            }
            private fun finishRendering(current: Int) {
                postVisualStateCallback(current.toLong(), object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        if (current != generation) return
                        post {
                            if (current != generation) return@post
                            ready = true
                            seek(pendingProgress)
                            report()
                        }
                    }
                })
            }
        }
        val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap(e.x / width.coerceAtLeast(1), e.y / height.coerceAtLeast(1)); return true }
            override fun onLongPress(e: MotionEvent) {
                val hit = hitTestResult
                if (hit.type == HitTestResult.IMAGE_TYPE || hit.type == HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    hit.extra?.let { document?.images?.get(it) }?.let(onImage)
                }
            }
        })
        var downX = 0f
        var downY = 0f
        var singlePointer = false
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { onTouch(); downX = event.x; downY = event.y; singlePointer = true }
                MotionEvent.ACTION_MOVE -> {
                    val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                    if (kotlin.math.abs(event.x - downX) > slop || kotlin.math.abs(event.y - downY) > slop) styleAnchor = null
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> singlePointer = false
                MotionEvent.ACTION_UP -> {
                    if (paged && singlePointer) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (kotlin.math.abs(dx) > width * 0.12f && kotlin.math.abs(dx) > kotlin.math.abs(dy)) onPage(if (dx < 0f) 1 else -1)
                    }
                    singlePointer = false
                }
            }
            detector.onTouchEvent(event)
            paged
        }
    }

    fun update(d: ChapterWebDocument, local: Map<String, String>, headers: Map<String, String>, http: OkHttpClient, initial: Float) {
        localImages = local; imageHeaders = headers; client = http
        if (document == d) return
        val previous = document
        if (ready && previous != null && previous.shell == d.shell && previous.images == d.images &&
            previous.script == d.script && previous.blocks.keys == d.blocks.keys) {
            val changed = d.blocks.filter { (id, html) -> previous.blocks[id] != html }
            document = d
            val styleChanged = previous.style != d.style
            if (changed.isNotEmpty() || styleChanged) {
                stopPageAnimation(snap = true)
                if (styleChanged && styleAnchor == null) styleAnchor = fraction()
                val patch = org.json.JSONArray()
                changed.forEach { (id, html) -> patch.put(org.json.JSONArray().put(id).put(html)) }
                val current = generation
                val style = org.json.JSONObject.quote(dimensions(d.style))
                evaluateJavascript(
                    "(function(updates,css){var style=document.getElementById('sakura-reader-style');if(style)style.textContent=css;updates.forEach(function(p){var el=document.querySelector('[data-sakura-block=\"'+p[0]+'\"]');if(el)el.innerHTML=p[1];});})(" + patch + "," + style + ");",
                ) {
                    settlePatch(current, d)
                }
            }
            return
        }
        stopPageAnimation(snap = true)
        pendingProgress = if (document == null) initial else styleAnchor ?: if (ready) fraction() else pendingProgress
        styleAnchor = null
        document = d
        ready = false
        generation++
        if (!d.paged || (width > 0 && height > 0)) renderDocument()
    }
    /** A font can change layout after CSS has been applied; wait for its actual readiness. */
    private fun settlePatch(current: Int, expected: ChapterWebDocument) {
        if (generation != current || document != expected || !ready) return
        fun finish() {
            postVisualStateCallback(current.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (generation == current && document == expected && ready) {
                        styleAnchor?.let { seek(it) }
                        styleAnchor = null
                        report()
                    }
                }
            })
        }
        if (styleAnchor == null) finish()
        else evaluateJavascript("document.fonts ? document.fonts.status : 'loaded'") { status ->
            if (generation == current && document == expected && ready) {
                if (status == "\"loading\"") postOnAnimation { settlePatch(current, expected) }
                else finish()
            }
        }
    }

    override fun destroy() {
        ready = false
        generation++
        styleAnchor = null
        stopPageAnimation()
        super.destroy()
    }

    private fun renderDocument() {
        val d = document ?: return
        if (d.paged && (width <= 0 || height <= 0)) return
        styleAnchor?.let { pendingProgress = it }
        styleAnchor = null
        ready = false
        generation++
        renderedWidth = width
        renderedHeight = height
        val html = dimensions(d.html)
        settings.useWideViewPort = d.paged
        settings.loadWithOverviewMode = false
        settings.javaScriptEnabled = true
        expectedPage = "${READER_ORIGIN}chapter/$generation"
        loadDataWithBaseURL(expectedPage, html, "text/html", "UTF-8", expectedPage)
    }
    private fun dimensions(value: String): String {
        if (!paged) return value
        val density = resources.displayMetrics.density.coerceAtLeast(0.1f)
        return value.replace("__SAKURA_VIEW_WIDTH__", (width / density).roundToInt().coerceAtLeast(1).toString())
            .replace("__SAKURA_VIEW_HEIGHT__", (height / density).roundToInt().coerceAtLeast(1).toString())
    }
    private fun range(): Int = (if (paged) computeHorizontalScrollRange() - computeHorizontalScrollExtent()
        else computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)
    private fun offset(): Int = if (paged) scrollX else scrollY
    private fun fraction(): Float = if (range() == 0) 0f else (offset().toFloat() / range()).coerceIn(0f, 1f)
    fun isShortChapter(): Boolean = ready && range() == 0
    fun seek(progress: Float) {
        styleAnchor = null
        stopPageAnimation()
        pendingProgress = progress.coerceIn(0f, 1f)
        if (!ready) return
        val target = (range() * pendingProgress).roundToInt()
        if (paged) {
            val step = width.coerceAtLeast(1)
            val snap = if (pendingProgress >= 1f) range() else ((target.toFloat() / step).roundToInt() * step).coerceIn(0, range())
            scrollTo(snap, 0)
        } else scrollTo(0, target)
    }
    fun turnPage(direction: Int) {
        if (!ready || !paged || direction == 0) return
        styleAnchor = null
        val step = width.coerceAtLeast(1)
        val base = if (pageAnimator != null) pageTarget else scrollX
        val target = (if (direction > 0) ((base / step + 1) * step)
            else (((base - 1).coerceAtLeast(0) / step) * step)).coerceIn(0, range())
        if (pageAnimator != null && target == pageTarget) return
        stopPageAnimation()
        if (target == scrollX) { report(); return }
        pageTarget = target
        val current = generation
        val animator = android.animation.ValueAnimator.ofInt(scrollX, target).apply {
            duration = 220L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a ->
                if (pageAnimator === a && generation == current && ready) {
                    scrollTo((a.animatedValue as Int).coerceIn(0, range()), 0)
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (pageAnimator !== animation) return
                    pageAnimator = null
                    if (generation == current && ready) {
                        scrollTo(target.coerceIn(0, range()), 0)
                        report()
                    }
                }
            })
        }
        pageAnimator = animator
        animator.start()
    }
    fun autoScrollBy(pixels: Int): Boolean { if (!ready) return true; if (paged) return false; scrollBy(0, pixels); return scrollY < range() }
    fun report() {
        if (ready && pageAnimator == null) {
            val limit = range()
            pendingProgress = fraction()
            onProgress(pendingProgress, limit > 0 && offset() >= limit)
        }
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (paged && w > 0 && h > 0 && (w != renderedWidth || h != renderedHeight)) {
            // Keep the last committed page position during resize, not an in-flight frame.
            stopPageAnimation()
            ready = false
            generation++
            val current = generation
            post { if (current == generation && document?.paged == true) renderDocument() }
        }
    }
    override fun onDetachedFromWindow() {
        stopPageAnimation(snap = true)
        super.onDetachedFromWindow()
    }
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) { super.onScrollChanged(l, t, oldl, oldt); report() }
    private fun blocked() = WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
    private fun imageType(file: File): String {
        // Downloads are named by URL hash, so sniff common image signatures.
        val b = ByteArray(12); file.inputStream().use { it.read(b) }
        return when {
            (b[0].toInt() and 255) == 0x89 && b[1] == 0x50.toByte() -> "image/png"
            (b[0].toInt() and 255) == 0xff && (b[1].toInt() and 255) == 0xd8 -> "image/jpeg"
            String(b, 0, 3, Charsets.US_ASCII) == "GIF" -> "image/gif"
            String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            else -> "image/*"
        }
    }
}

@Composable
internal fun ChapterWebReader(
    document: ChapterWebDocument, localImages: Map<String, String>, imageHeaders: Map<String, String>,
    http: OkHttpClient, initialProgress: Float, view: ChapterWebView,
    onProgress: (Float, Boolean) -> Unit, onTap: (Float, Float) -> Unit, onTouch: () -> Unit, onImage: (String) -> Unit,
    modifier: Modifier = Modifier,
    paged: Boolean = false,
    onPage: (Int) -> Unit = {},
) {
    val progressCallback by rememberUpdatedState(onProgress)
    val tapCallback by rememberUpdatedState(onTap)
    val touchCallback by rememberUpdatedState(onTouch)
    val imageCallback by rememberUpdatedState(onImage)
    val pageCallback by rememberUpdatedState(onPage)
    AndroidView(factory = { view }, modifier = modifier.fillMaxSize(), update = {
        it.onProgress = { progress, end -> progressCallback(progress, end) }
        it.onTap = { x, y -> tapCallback(x, y) }
        it.onTouch = { touchCallback() }
        it.onImage = { url -> imageCallback(url) }
        it.onPage = { direction -> pageCallback(direction) }
        it.update(document, localImages, imageHeaders, http, initialProgress)
    })
}
