// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicInteger

/** Store only visited paths so a domain's cookies can be expired at their original paths. */
internal class SourceCookies(context: Context) {
    private val app = context.applicationContext
    private val prefs = context.roomPreferences("fuyu_cookie_paths")
    fun visited(url: String) {
        val parsed = url.toHttpUrlOrNull() ?: return
        val paths = prefs.getStringSet(parsed.host, emptySet()).orEmpty().toMutableSet()
        val segments = parsed.pathSegments
        var path = ""
        paths.add("/")
        segments.take(24).forEach { segment ->
            if (segment.isNotEmpty()) { path += "/" + java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20"); paths.add(path); paths.add("$path/") }
        }
        prefs.edit().putStringSet(parsed.host, paths.takeLastCompat(256)).apply()
    }
    suspend fun clear(host: String) = withContext(Dispatchers.Main.immediate) {
        val domain = normalizeSourceDomain(host) ?: return@withContext
        val manager = CookieManager.getInstance()
        val paths = (prefs.getStringSet(domain, emptySet()).orEmpty() + "/").take(256)
        val names = paths.flatMap { path ->
            runCatching { manager.getCookie("https://$domain$path").orEmpty().split(';').map { it.substringBefore('=').trim() } }
                .getOrDefault(emptyList())
        }.filter { it.isNotBlank() && it.none { c -> c == '\r' || c == '\n' || c == ';' } }.distinct().take(128)
        val tasks = paths.flatMap { path -> names.flatMap { name ->
            listOf("", "; Domain=$domain").map { suffix -> Triple(path, name, suffix) }
        } }
        if (tasks.isNotEmpty()) suspendCancellableCoroutine<Unit> { continuation ->
            val remaining = AtomicInteger(tasks.size)
            for ((path, name, suffix) in tasks) {
                manager.setCookie("https://$domain$path", "$name=; Max-Age=0; Path=$path$suffix; Secure") {
                    if (remaining.decrementAndGet() == 0 && continuation.isActive) continuation.resume(Unit)
                }
            }
        }
        manager.flush()
        prefs.edit().remove(domain).apply()
    }

    suspend fun prepare(scope: SourceBrowserScope, url: String) = withContext(Dispatchers.Main.immediate) {
        visited(url)
        clear(scope.domain)
        val host = android.net.Uri.parse(url).host
        if (host != null && host != scope.domain && host.endsWith(".${scope.domain}")) clear(host)
        val cookies = SourceSessionStore(app).forBrowser(scope)
        for ((origin, cookie) in cookies) suspendCancellableCoroutine<Unit> { continuation ->
            CookieManager.getInstance().setCookie(origin, cookie.toString()) {
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
        CookieManager.getInstance().flush()
    }
}
private fun <T> Collection<T>.takeLastCompat(n: Int): Set<T> = toList().takeLast(n).toSet()
