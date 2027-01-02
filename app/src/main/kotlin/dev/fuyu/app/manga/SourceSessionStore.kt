// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class SourceBrowserScope(val source: String, val domain: String)

/** Cookies are encrypted locally and partitioned by parser source and cookie domain. */
internal class SourceSessionStore(context: Context) {
    private val prefs = context.roomPreferences("fuyu_source_sessions")
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<Pair<HttpUrl, Cookie>>>>()
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun read(source: String): List<Pair<HttpUrl, Cookie>> = runCatching {
        val raw = prefs.getString(source, null) ?: return emptyList()
        cache[source]?.takeIf { it.first == raw }?.let { return it.second }
        val bytes = Base64.decode(raw, Base64.NO_WRAP)
        require(bytes.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val rows = JSONArray(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8))
        (0 until rows.length()).mapNotNull { i ->
            val item = rows.getJSONObject(i)
            val url = item.getString("url").toHttpUrlOrNull() ?: return@mapNotNull null
            val cookie = Cookie.parse(url, item.getString("cookie")) ?: return@mapNotNull null
            if (cookie.expiresAt > System.currentTimeMillis()) url to cookie else null
        }.also { cache[source] = raw to it }
    }.getOrDefault(emptyList())

    private fun write(source: String, items: List<Pair<HttpUrl, Cookie>>) {
        if (items.isEmpty()) { prefs.edit().remove(source).commit(); cache.remove(source); return }
        val rows = JSONArray()
        items.takeLast(256).forEach { (url, cookie) ->
            rows.put(JSONObject().put("url", url.newBuilder().query(null).fragment(null).build().toString())
                .put("cookie", cookie.toString()))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(rows.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(source, Base64.encodeToString(data, Base64.NO_WRAP)).commit())
    }
    fun jar(source: String): CookieJar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> = load(source, url)
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = save(source, url, cookies)
    }
    fun load(source: String, url: HttpUrl): List<Cookie> = synchronized(lock) {
        if (!url.isHttps) emptyList() else read(source).map { it.second }.filter { it.matches(url) }
    }
    fun save(source: String, url: HttpUrl, cookies: List<Cookie>) = synchronized(lock) {
        if (!url.isHttps || cookies.isEmpty()) return@synchronized
        val items = read(source).toMutableList()
        for (cookie in cookies) {
            items.removeAll { (_, old) -> old.name == cookie.name && old.domain == cookie.domain && old.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) items.add(url to cookie)
        }
        write(source, items)
    }
    fun clear(source: String, domain: String) = synchronized(lock) {
        val host = normalizeSourceDomain(domain) ?: return@synchronized
        write(source, read(source).filterNot { (url, _) -> url.host == host || url.host.endsWith(".$host") })
    }
    fun capture(scope: SourceBrowserScope, url: String, header: String?) {
        val parsed = url.toHttpUrlOrNull() ?: return
        val domain = normalizeSourceDomain(scope.domain) ?: return
        if (!parsed.isHttps || (parsed.host != domain && !parsed.host.endsWith(".$domain")) || header.isNullOrBlank()) return
        val cookies = header.split(';').mapNotNull { part ->
            Cookie.parse(parsed, part.trim() + "; Path=/; Secure")
        }
        save(scope.source, parsed, cookies)
    }
    fun forBrowser(scope: SourceBrowserScope): List<Pair<String, Cookie>> = synchronized(lock) {
        val domain = normalizeSourceDomain(scope.domain) ?: return@synchronized emptyList()
        read(scope.source).filter { (url, _) -> url.host == domain || url.host.endsWith(".$domain") }
            .map { (url, cookie) -> url.toString() to cookie }
    }
    companion object {
        private const val ALIAS = "fuyu_source_sessions_v1"
        private val lock = Any()
    }
}
