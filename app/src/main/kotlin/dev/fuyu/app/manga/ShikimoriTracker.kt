// SPDX-License-Identifier: GPL-3.0-only
// Personal tracking follows Kotatsu-Redo's Shikimori repository and scrobbler.
// No shared application credentials or source session cookies are used.
package dev.fuyu.app.manga

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class TrackerAccount(val id: Long, val name: String)
internal data class TrackerTitle(val id: Long, val name: String, val russian: String) {
    override fun toString() = russian.ifBlank { name }
}
internal enum class TrackerStatus(val wire: String) {
    PLANNED("planned"), READING("watching"), RE_READING("rewatching"), COMPLETED("completed"), ON_HOLD("on_hold"), DROPPED("dropped")
}
internal data class TrackerLink(val target: Long, val user: Long, val branch: String, val translator: String,
    val pending: Int = 0, val status: String? = null, val expectedStatus: String? = null, val conflict: Boolean = false) {
    fun json() = JSONObject().put("target", target).put("user", user).put("branch", branch).put("translator", translator)
        .put("pending", pending).put("status", status ?: JSONObject.NULL)
        .put("expectedStatus", expectedStatus ?: JSONObject.NULL).put("conflict", conflict)
    companion object {
        fun from(o: JSONObject) = TrackerLink(o.getLong("target"), o.getLong("user"), o.optString("branch"),
            o.optString("translator"), o.optInt("pending"), if (o.isNull("status")) null else o.optString("status"),
            if (o.isNull("expectedStatus")) null else o.optString("expectedStatus"), o.optBoolean("conflict"))
    }
}

/** Encrypt tokens and the pending PKCE verifier with a device-bound Android Keystore key. */
private class TrackerVault(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_shiki_vault", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun write(value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(data, Base64.NO_WRAP)).commit())
    }
    @Synchronized fun read(): JSONObject? = runCatching {
        val iv = Base64.decode(prefs.getString("iv", null) ?: return null, Base64.NO_WRAP)
        val data = Base64.decode(prefs.getString("data", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        JSONObject(cipher.doFinal(data).toString(Charsets.UTF_8))
    }.getOrNull()
    @Synchronized fun clear() { prefs.edit().clear().commit() }
    companion object { private const val ALIAS = "fuyu_shikimori_tokens" }
}

internal fun trackerChapterNumber(number: Float): Int? =
    number.takeIf { it.isFinite() && it >= 1 && it <= 100000 && it % 1f == 0f }?.toInt()

internal class ShikimoriTracker(context: Context) {
    private val app = context.applicationContext
    private val vault = TrackerVault(app)
    private val prefs = app.getSharedPreferences("fuyu_shiki_links", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apiLock = Mutex()
    private val tokenLock = Mutex()
    private val syncLock = Mutex()
    private var lastRequest = 0L
    @Volatile private var privateSession = false
    private fun readAccount(): TrackerAccount? = vault.read()?.takeIf { it.has("userId") }?.let {
        TrackerAccount(it.optLong("userId"), it.optString("userName"))
    }
    private val _account = MutableStateFlow(readAccount())
    val account = _account.asStateFlow()
    private val _notice = MutableStateFlow("")
    val notice = _notice.asStateFlow()
    val clientId: String get() = prefs.getString("clientId", "").orEmpty()
    val linksChanged = MutableStateFlow(0)
    private fun linkKey(manga: Manga) = mangaKey(manga.source.name, manga.id)
    fun link(manga: Manga): TrackerLink? = runCatching {
        TrackerLink.from(JSONObject(prefs.getString(linkKey(manga), null) ?: return null))
    }.getOrNull()
    @Synchronized private fun putLink(key: String, link: TrackerLink?) {
        val edit = prefs.edit()
        if (link == null) edit.remove(key) else edit.putString(key, link.json().toString())
        check(edit.commit())
        linksChanged.value++
    }
    fun setPrivate(value: Boolean) { privateSession = value; if (!value) retryPending() }
    fun authorize(id: String): Uri {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        _notice.value = ""
        val random = SecureRandom()
        fun randomValue(): String = ByteArray(32).also(random::nextBytes).let {
            Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }
        val state = randomValue(); val verifier = randomValue()
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val old = vault.read() ?: JSONObject()
        old.put("pendingState", state).put("verifier", verifier).put("pendingClient", id)
            .put("pendingAt", System.currentTimeMillis())
        vault.write(old)
        prefs.edit().putString("clientId", id).apply()
        return "https://shikimori.io/oauth/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code").addQueryParameter("client_id", id)
            .addQueryParameter("redirect_uri", REDIRECT).addQueryParameter("scope", "user_rates")
            .addQueryParameter("state", state).addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256").build().toString().let(Uri::parse)
    }
    fun callback(uri: Uri) {
        if (uri.scheme != "fuyu" || uri.host != "shikimori" || uri.path != "/oauth") return
        scope.launch {
            try {
                tokenLock.withLock {
                    val data = requireNotNull(vault.read())
                    val state = requireNotNull(uri.getQueryParameter("state"))
                    require(MessageDigest.isEqual(state.toByteArray(), data.getString("pendingState").toByteArray()))
                    require(System.currentTimeMillis() - data.getLong("pendingAt") in 0..600_000)
                    val verifier = data.getString("verifier")
                    val id = data.getString("pendingClient")
                    data.remove("pendingState"); data.remove("verifier"); data.remove("pendingClient"); data.remove("pendingAt")
                    vault.write(data)
                    val code = requireNotNull(uri.getQueryParameter("code"))
                    val tokens = tokenRequest(mapOf("grant_type" to "authorization_code", "client_id" to id,
                        "redirect_uri" to REDIRECT, "code" to code, "code_verifier" to verifier))
                    val who = request("/api/users/whoami", tokens.getString("access_token"))
                    val account = TrackerAccount(who.getLong("id"), who.getString("nickname"))
                    tokens.put("clientId", id).put("userId", account.id).put("userName", account.name)
                    vault.write(tokens); _account.value = account
                    _notice.value = "connected"
                }
                retryPending()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _notice.value = "auth_failed" }
        }
    }
    private suspend fun call(path: String, token: String? = null, method: String = "GET", body: RequestBody? = null): String =
        apiLock.withLock {
            val now = android.os.SystemClock.elapsedRealtime()
            delay((750 - (now - lastRequest)).coerceAtLeast(0))
            val url = ("https://shikimori.io" + path).toHttpUrl()
            require(url.host == "shikimori.io" && url.isHttps)
            val request = Request.Builder().url(url).header("User-Agent", "Fuyu")
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .method(method, body).build()
            withContext(Dispatchers.IO) {
                if (privateSession) throw java.io.IOException("Private session")
                lastRequest = android.os.SystemClock.elapsedRealtime()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw TrackerHttpError(response.code)
                    val out = ByteArrayOutputStream()
                    requireNotNull(response.body).byteStream().use { copyLimited(it, out, 2L * 1024 * 1024) { true } }
                    out.toString("UTF-8")
                }
            }
        }
    private suspend fun request(path: String, token: String? = null, method: String = "GET", body: RequestBody? = null): JSONObject =
        JSONObject(call(path, token, method, body))
    private suspend fun tokenRequest(fields: Map<String, String>): JSONObject {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val response = request("/oauth/token", method = "POST", body = form)
        require(response.has("access_token") && response.has("refresh_token"))
        response.put("expiresAt", System.currentTimeMillis() + response.optLong("expires_in", 3600).coerceIn(60, 86400 * 30) * 1000)
        return response
    }
    private suspend fun access(force: Boolean = false): String = tokenLock.withLock {
        val old = requireNotNull(vault.read())
        if (!force && old.optLong("expiresAt") > System.currentTimeMillis() + 30_000) return@withLock old.getString("access_token")
        val fresh = tokenRequest(mapOf("grant_type" to "refresh_token", "client_id" to old.getString("clientId"),
            "refresh_token" to old.getString("refresh_token")))
        for (key in listOf("clientId", "userId", "userName")) fresh.put(key, old.get(key))
        vault.write(fresh)
        fresh.getString("access_token")
    }
    suspend fun search(term: String): List<TrackerTitle> {
        require(term.isNotBlank())
        val url = "https://shikimori.io/api/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("search", term.take(200)).addQueryParameter("limit", "15").build()
        val a = JSONArray(call(url.encodedPath + "?" + url.encodedQuery))
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let {
            TrackerTitle(it.optLong("id"), it.optString("name"), it.optString("russian"))
        } }.filter { it.id > 0 }
    }
    private suspend fun rate(target: Long, token: String, user: Long): JSONObject? {
        val a = JSONArray(call("/api/v2/user_rates?user_id=$user&target_id=$target&target_type=Manga", token))
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull {
            it.optLong("user_id") == user && it.optLong("target_id") == target && it.optString("target_type") == "Manga"
        }
    }
    suspend fun remoteStatus(target: Long): String? {
        val user = requireNotNull(account.value).id
        return rate(target, access(), user)?.optString("status")
    }
    @Synchronized fun bind(manga: Manga, target: Long, branch: String, translator: String, status: TrackerStatus?, expected: String?) {
        val user = requireNotNull(account.value).id
        require(target > 0 && !privateSession)
        putLink(linkKey(manga), TrackerLink(target, user, branch, translator, status = status?.wire, expectedStatus = expected))
        retryPending()
    }
    @Synchronized fun unlink(manga: Manga) { putLink(linkKey(manga), null) }
    @Synchronized fun completed(manga: Manga, chapter: MangaChapter) {
        if (privateSession) return
        val number = trackerChapterNumber(chapter.number) ?: return
        val key = linkKey(manga)
        val link = link(manga) ?: return
        if (link.user != account.value?.id || link.branch != chapterBranch(chapter) || link.translator != chapterTranslator(chapter)) return
        putLink(key, link.copy(pending = maxOf(link.pending, number)))
        retryPending()
    }
    fun retryPending() {
        if (privateSession || account.value == null) return
        scope.launch {
            syncLock.withLock {
                if (privateSession) return@withLock
                val user = account.value?.id ?: return@withLock
                val keys = prefs.all.keys.filter { it.matches(Regex("[0-9a-f]{64}")) }
                for (key in keys) {
                    if (privateSession) break
                    val link = runCatching { TrackerLink.from(JSONObject(prefs.getString(key, "{}")!!)) }.getOrNull() ?: continue
                    if (link.user != user || link.conflict || (link.pending == 0 && link.status == null)) continue
                    try {
                        var token = access()
                        var remote = rate(link.target, token, user)
                        val remoteStatus = remote?.optString("status")
                        if (link.status != null && remote != null && remoteStatus != link.expectedStatus && remoteStatus != link.status) {
                            putLink(key, link.copy(conflict = true)); continue
                        }
                        val fields = JSONObject()
                        if (link.pending > (remote?.optInt("chapters") ?: 0)) fields.put("chapters", link.pending)
                        if (link.status != null && link.status != remoteStatus) fields.put("status", link.status)
                        if (privateSession) break
                        if (fields.length() > 0) {
                            val method: String; val path: String
                            if (remote == null) {
                                fields.put("user_id", user).put("target_id", link.target).put("target_type", "Manga")
                                method = "POST"; path = "/api/v2/user_rates"
                            } else { method = "PATCH"; path = "/api/v2/user_rates/${remote.getLong("id")}" }
                            val body = JSONObject().put("user_rate", fields).toString().toRequestBody("application/json".toMediaType())
                            remote = try { request(path, token, method, body) }
                            catch (e: TrackerHttpError) {
                                if (e.code != 401) throw e
                                token = access(force = true)
                                request(path, token, method, body)
                            }
                        }
                        synchronized(this@ShikimoriTracker) {
                            val latest = runCatching { TrackerLink.from(JSONObject(prefs.getString(key, "{}")!!)) }.getOrNull()
                            if (latest?.target == link.target && latest.user == link.user) {
                                putLink(key, latest.copy(pending = if (latest.pending <= (remote?.optInt("chapters") ?: 0)) 0 else latest.pending,
                                    status = if (latest.status == link.status) null else latest.status, conflict = false))
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Keep the queue for the next explicit or network retry. */ }
                }
            }
        }
    }
    suspend fun disconnect(): Boolean = syncLock.withLock {
        val revoked = try {
            val data = requireNotNull(vault.read())
            val form = FormBody.Builder().add("client_id", data.getString("clientId"))
                .add("token", data.getString("refresh_token")).build()
            call("/oauth/revoke", method = "POST", body = form)
            true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
        tokenLock.withLock {
            vault.clear()
            synchronized(this) { prefs.edit().clear().commit(); linksChanged.value++ }
            _account.value = null; _notice.value = if (revoked) "disconnected" else "revoke_failed"
        }
        revoked
    }
    init {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        runCatching {
            connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { retryPending() }
            })
        }
    }
    companion object { const val REDIRECT = "fuyu://shikimori/oauth" }
}
private class TrackerHttpError(val code: Int) : Exception()
