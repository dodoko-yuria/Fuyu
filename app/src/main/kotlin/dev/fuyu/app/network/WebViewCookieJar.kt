package dev.fuyu.app.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** Куки OkHttp = куки WebView: пройденная в WebView проверка Cloudflare действует и для запросов плагинов. */
class WebViewCookieJar : CookieJar {
    private fun manager(): CookieManager? = runCatching { CookieManager.getInstance() }.getOrNull()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.isHttps || cookies.isEmpty()) return
        val cm = manager() ?: return
        val u = url.toString()
        cookies.forEach { cm.setCookie(u, it.toString()) }
        cm.flush()
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!url.isHttps) return emptyList()
        val s = manager()?.getCookie(url.toString()) ?: return emptyList()
        return s.split(";").mapNotNull { Cookie.parse(url, it.trim()) }
    }
}
