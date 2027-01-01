// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.net.Uri
import android.view.View
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import java.io.ByteArrayInputStream
import java.io.File

private const val BOOK_HOST = "fuyu-book.invalid"

private fun bookUrl(path: String, fragment: String? = null): String {
    val builder = Uri.Builder().scheme("https").authority(BOOK_HOST)
    path.split('/').forEach { builder.appendPath(it) }
    if (!fragment.isNullOrEmpty()) builder.fragment(fragment)
    return builder.build().toString()
}

private fun mimeForBook(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "xhtml", "html", "htm" -> "text/html"
    "css" -> "text/css"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "svg" -> "image/svg+xml"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    "ttf" -> "font/ttf"
    "otf" -> "font/otf"
    else -> "application/octet-stream"
}

private fun deniedBookResource() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
    emptyMap(), ByteArrayInputStream(ByteArray(0)))

private fun bookResource(file: File, uri: Uri): WebResourceResponse {
    if (uri.scheme != "https" || uri.host != BOOK_HOST) return deniedBookResource()
    val path = uri.path?.removePrefix("/") ?: return deniedBookResource()
    if (!safeArchivePath(path)) return deniedBookResource()
    return try {
        val bytes = archiveBytes(file, path)
        val mime = mimeForBook(path)
        WebResourceResponse(mime, if (mime.startsWith("text/") || mime == "image/svg+xml") "UTF-8" else null,
            200, "OK", mapOf("Content-Security-Policy" to "default-src 'none'; img-src https://$BOOK_HOST data:; style-src https://$BOOK_HOST 'unsafe-inline'; font-src https://$BOOK_HOST"),
            ByteArrayInputStream(bytes))
    } catch (_: Exception) { deniedBookResource() }
}

@Composable
internal fun BookContentsDialog(links: List<BookLink>, onDismiss: () -> Unit, onSelect: (BookLink) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(uiText(R.string.book_contents)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(links) { link -> TextButton(onClick = { onSelect(link) }, modifier = Modifier.fillMaxWidth()) { Text(link.title) } }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.action_close)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpubReaderScreen(state: MangaState, vm: MangaViewModel, book: LocalBook, onBack: () -> Unit,
    onOpenWeb: (String) -> Unit) {
    val session = state.session ?: return
    val chapter = state.chapter ?: session.chapter
    val page = state.pageIndex.coerceIn(book.pages.indices)
    val archive = remember(session) { vm.localArchive(session.manga.id) }
    val marks by vm.bookmarks.collectAsStateWithLifecycle()
    val marked = marks.any { vm.bookmarkOnPage(it, session, chapter.id, page) }
    var contents by remember { mutableStateOf(false) }
    var fragment by remember(session) { mutableStateOf<Pair<Int, String?>?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var error by remember(session, page) { mutableStateOf(false) }
    var retry by remember(session, page) { mutableIntStateOf(0) }

    fun navigate(target: Int, anchor: String? = null) {
        if (target !in book.pages.indices) return
        fragment = target to anchor
        if (target == page) {
            if (anchor != null) web?.loadUrl(bookUrl(book.pages[target], anchor))
        } else session.pageIndex(chapter.id, target)?.let { vm.selectPage(it, completeOnLast = false) }
    }

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            var last = android.os.SystemClock.elapsedRealtime()
            try {
                while (true) {
                    kotlinx.coroutines.delay(15_000)
                    val now = android.os.SystemClock.elapsedRealtime()
                    vm.recordReadingTime(session.manga, (now - last).coerceIn(0, 60_000))
                    last = now
                }
            } finally { vm.recordReadingTime(session.manga, (android.os.SystemClock.elapsedRealtime() - last).coerceIn(0, 60_000)) }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(session.manga.title, maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText(R.string.action_back)) } },
            actions = {
                if (book.outline.isNotEmpty()) IconButton(onClick = { contents = true }) {
                    Icon(Icons.Default.MenuBook, uiText(R.string.book_contents))
                }
                IconButton(onClick = { vm.togglePageBookmark(session, chapter.id, page) }) {
                    Icon(if (marked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, uiText(R.string.kt_add_bookmark))
                }
            })
    }, bottomBar = {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { navigate(page - 1) }, enabled = page > 0) { Text(uiText(R.string.reader_tap_previous)) }
            Text("${page + 1} / ${book.pages.size}", Modifier.padding(12.dp))
            TextButton(onClick = { navigate(page + 1) }, enabled = page < book.pages.lastIndex) { Text(uiText(R.string.reader_tap_next)) }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (error) {
                TextButton(onClick = { error = false; retry++ }) { Text(uiText(R.string.manga_retry)) }
            } else key(session, page, retry) {
                val path = book.pages[page]
                val initialOffset = vm.readerOffset(session, chapter.id, page)
                val anchor = fragment?.takeIf { it.first == page }?.second
                val owned = remember { arrayOfNulls<WebView>(1) }
                DisposableEffect(Unit) {
                    onDispose {
                        owned[0]?.let { it.setOnScrollChangeListener(null); it.stopLoading(); it.destroy() }
                        if (web === owned[0]) web = null
                    }
                }
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                    WebView(context).apply {
                        web = this
                        owned[0] = this
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.domStorageEnabled = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        var loaded = false
                        var lastFraction = initialOffset
                        fun range() = (contentHeight * scale - height).coerceAtLeast(0f)
                        setOnScrollChangeListener { _, _, y, _, _ ->
                            if (loaded && range() > 0) {
                                lastFraction = (y / range()).coerceIn(0f, 1f)
                                session.pageIndex(chapter.id, page)?.let { vm.recordPageOffset(session, it, lastFraction) }
                                if (lastFraction >= .999f && page == book.pages.lastIndex) vm.completeChapter(chapter.id)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                                bookResource(archive, request.url)
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val uri = request.url
                                if (uri.scheme == "https" && uri.host == BOOK_HOST) {
                                    val target = book.pages.indexOf(uri.path?.removePrefix("/"))
                                    if (target == page) return false
                                    if (target >= 0 && request.isForMainFrame) navigate(target, uri.fragment)
                                } else if (request.hasGesture() && uri.scheme in setOf("https", "http")) onOpenWeb(uri.toString())
                                return true
                            }
                            override fun onPageFinished(view: WebView, url: String?) {
                                view.postDelayed({
                                    if (anchor == null && initialOffset > 0) view.scrollTo(0, (range() * initialOffset).toInt())
                                    loaded = true
                                    if (range() == 0f && page == book.pages.lastIndex) vm.completeChapter(chapter.id)
                                }, 100)
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                if (request.isForMainFrame) error = true
                            }
                        }
                        addOnLayoutChangeListener { view: View, l, t, r, b, oldL, oldT, oldR, oldB ->
                            if (loaded && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                                val fraction = lastFraction
                                view.postDelayed({ view.scrollTo(0, (range() * fraction).toInt()) }, 150)
                            }
                        }
                        loadUrl(bookUrl(path, anchor))
                    }
                })
            }
        }
    }
    if (contents) BookContentsDialog(book.outline, { contents = false }) { link ->
        contents = false
        navigate(link.page, link.fragment)
    }
}
