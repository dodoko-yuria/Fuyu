// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.Manga
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RecommendationOptions(
    val personal: Boolean = true, val excludeLibrary: Boolean = true, val excludeRead: Boolean = true,
    val adult: Boolean = false, val shareTitles: Boolean = false,
    val catalogs: Set<String> = emptySet(), val sources: Set<String> = emptySet(),
    val languages: Set<String> = emptySet(), val excludedGenres: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val wifiOnly: Boolean = false, val notifications: Boolean = false,
)

internal data class ExternalManga(
    val key: String, val catalog: String, val title: String, val cover: String?, val genres: Set<String>,
    val aliases: Set<String> = emptySet(), val authors: Set<String> = emptySet(),
    val workIds: Set<String> = emptySet(), val format: String? = null,
)
internal val recommendationCatalogs = setOf("AniList", "Shikimori", "MangaUpdates")
internal fun RecommendationOptions.fields(): Map<String, Any> = mapOf(
    "personal" to personal, "library" to excludeLibrary, "read" to excludeRead, "adult" to adult,
    "share" to shareTitles, "wifiOnly" to wifiOnly, "notifications" to notifications,
    "catalogs" to catalogs.toList(), "sources" to sources.toList(), "languages" to languages.toList(),
    "genres" to excludedGenres.toList(), "hidden" to hidden.toList(),
)
internal fun recommendationOptions(fields: Map<String, Any?>): RecommendationOptions {
    fun bool(key: String, default: Boolean = false) = fields[key] as? Boolean ?: default
    fun set(key: String) = (fields[key] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
    return RecommendationOptions(personal = bool("personal", true), excludeLibrary = bool("library", true),
        excludeRead = bool("read", true), adult = bool("adult"), shareTitles = bool("share"),
        catalogs = set("catalogs").intersect(recommendationCatalogs), sources = set("sources"),
        languages = set("languages"), excludedGenres = set("genres"), hidden = set("hidden"),
        wifiOnly = bool("wifiOnly"), notifications = bool("notifications"))
}
internal fun permittedSeeds(catalog: String, options: RecommendationOptions, titles: List<String>): List<String> =
    if (catalog == "MangaUpdates" && catalog in options.catalogs && options.shareTitles) titles.take(3) else emptyList()

internal data class CatalogLoads<T>(val items: List<T>, val failures: Int)
internal suspend fun <T> loadRecommendationCatalogs(options: RecommendationOptions, titles: List<String>,
    fetch: suspend (String, List<String>) -> List<T>): CatalogLoads<T> = coroutineScope {
    val permits = Semaphore(3)
    val results = options.catalogs.intersect(recommendationCatalogs).sorted().map { catalog -> async {
        permits.withPermit {
            try { fetch(catalog, permittedSeeds(catalog, options, titles)) to false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList<T>() to true }
        }
    } }.awaitAll()
    CatalogLoads(results.flatMap { it.first }, results.count { it.second })
}

internal fun normalizedGenre(s: String) = when (val value = s.trim().lowercase(Locale.ROOT)) {
    "боевик", "экшен" -> "action"
    "приключения" -> "adventure"
    "комедия" -> "comedy"
    "драма" -> "drama"
    "фэнтези" -> "fantasy"
    "ужасы", "хоррор" -> "horror"
    "детектив", "мистика" -> "mystery"
    "романтика" -> "romance"
    "научная фантастика" -> "sci-fi"
    "повседневность" -> "slice of life"
    else -> value
}

internal class MangaRecommendationPreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_recommendation_preferences")
    private fun load() = runCatching {
        val o = JSONObject(prefs.getString("settings", "{}") ?: "{}")
        val fields = mutableMapOf<String, Any?>()
        for (key in o.keys()) {
            val array = o.optJSONArray(key)
            fields[key] = if (array != null) (0 until array.length()).map { array.optString(it) } else o.opt(key)
        }
        recommendationOptions(fields)
    }.getOrDefault(RecommendationOptions())
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()
    @Synchronized fun reload() { _state.value = load() }
    @Synchronized fun save(value: RecommendationOptions) {
        val o = JSONObject()
        value.fields().forEach { (key, field) -> o.put(key, if (field is List<*>) JSONArray(field) else field) }
        prefs.edit().putString("settings", o.toString()).apply()
        _state.value = load()
    }
    fun hide(key: String) = save(_state.value.copy(hidden = _state.value.hidden + key))
}

/** Public catalogs are contacted only when explicitly enabled. Title queries require a separate opt-in. */
internal class CatalogHttpError(val code: Int, val retrySeconds: Long?) : IOException("HTTP $code")
internal fun catalogCooldown(seconds: Long?): Long = (seconds ?: 60L).coerceIn(1L, 86_400L) * 1000L

internal class MangaRecommendations(client: OkHttpClient, private val clock: () -> Long = System::currentTimeMillis) {
    private val retryAt = ConcurrentHashMap<String, Long>()
    // External catalogs must never receive source cookies or authentication interceptors.
    private val http = client.newBuilder().cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .apply { interceptors().clear(); networkInterceptors().clear() }
        .followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    private fun string(o: JSONObject?, key: String) = o?.takeUnless { it.isNull(key) }?.optString(key)?.trim()
        ?.takeIf { it.isNotBlank() && it != "null" }
    private fun objects(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull(a::optJSONObject)
    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    private suspend fun request(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) throw CatalogHttpError(it.code, it.header("Retry-After")?.toLongOrNull())
                        val out = ByteArrayOutputStream()
                        requireNotNull(it.body).byteStream().use { input -> copyLimited(input, out, 2L * 1024 * 1024) { continuation.isActive } }
                        out.toString("UTF-8")
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
            }
        })
    }
    private fun get(url: String) = Request.Builder().url(url).header("Accept", "application/json").build()
    private fun post(url: String, body: JSONObject) = Request.Builder().url(url).header("Accept", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()

    suspend fun load(catalog: String, options: RecommendationOptions, seeds: List<String>): List<ExternalManga> {
        if (catalog !in options.catalogs || catalog !in recommendationCatalogs) return emptyList()
        if ((retryAt[catalog] ?: 0L) > clock()) throw IOException("Catalog rate limited")
        try {
            return when (catalog) {
        "AniList" -> {
            val query = """
                query {
                  Page(page:1,perPage:30) {
                    media(type:MANGA,format_in:[MANGA,ONE_SHOT],sort:POPULARITY_DESC${if (options.adult) "" else ",isAdult:false"}) {
                      id idMal format isAdult title { english romaji native } coverImage { large } genres
                      staff(perPage: 8) { edges { role node { name { full } } } }
                    }
                  }
                }
            """.trimIndent()
            val page = JSONObject(request(post("https://graphql.anilist.co", JSONObject().put("query", query))))
                .getJSONObject("data").getJSONObject("Page").getJSONArray("media")
            objects(page).mapNotNull { o ->
                if (o.optString("format") !in setOf("MANGA", "ONE_SHOT") ||
                    !options.adult && (o.isNull("isAdult") || o.optBoolean("isAdult"))) return@mapNotNull null
                val title = o.optJSONObject("title")
                val name = string(title, "english") ?: string(title, "romaji") ?: string(title, "native") ?: return@mapNotNull null
                val id = o.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                ExternalManga("anilist:$id", catalog, name, string(o.optJSONObject("coverImage"), "large")?.takeIf { it.startsWith("https://") },
                    strings(o.optJSONArray("genres")).map(::normalizedGenre).toSet(),
                    listOfNotNull(string(title, "english"), string(title, "romaji"), string(title, "native")).toSet(),
                    objects(o.optJSONObject("staff")?.optJSONArray("edges")).filter { it.optString("role").contains("Story", true) }
                        .mapNotNull { string(it.optJSONObject("node")?.optJSONObject("name"), "full") }.toSet(),
                    listOfNotNull("anilist:$id", o.optInt("idMal").takeIf { it > 0 }?.let { "mal:$it" }).toSet(),
                    string(o, "format"))
            }
        }
        "Shikimori" -> {
            val url = "https://shikimori.one/api/mangas?limit=30&order=popularity&censored=" + !options.adult
            val page = JSONArray(request(get(url)))
            objects(page).mapNotNull { o ->
                val kind = string(o, "kind")?.lowercase(Locale.ROOT) ?: return@mapNotNull null
                if (kind !in setOf("manga", "manhwa", "manhua", "one_shot", "doujin")) return@mapNotNull null
                if (!options.adult && (o.optBoolean("is_censored") || o.optString("rating") in setOf("r_plus", "rx"))) return@mapNotNull null
                val id = o.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
                val name = string(o, "russian") ?: string(o, "name") ?: return@mapNotNull null
                val raw = string(o.optJSONObject("image"), "original") ?: string(o.optJSONObject("image"), "preview")
                val cover = raw?.let { when {
                    it.startsWith("//") -> "https:$it"
                    it.startsWith("/") -> "https://shikimori.one$it"
                    else -> it
                } }?.takeIf { it.startsWith("https://") }
                ExternalManga("shikimori:$id", catalog, name, cover,
                    objects(o.optJSONArray("genres")).mapNotNull { string(it, "name")?.let(::normalizedGenre) }.toSet(),
                    listOfNotNull(string(o, "name"), string(o, "japanese")).toSet(), format = kind)
            }
        }
        "MangaUpdates" -> {
            if (!options.shareTitles) emptyList() else {
                val result = mutableListOf<ExternalManga>()
                for (seed in seeds.take(3)) {
                    val page = JSONObject(request(post("https://api.mangaupdates.com/v1/series/search",
                        JSONObject().put("search", seed).put("page", 1).put("perpage", 5))))
                    for (hit in objects(page.optJSONArray("results"))) {
                        val record = hit.optJSONObject("record") ?: continue
                        if (record.optString("type") !in setOf("Manga", "Manhwa", "Manhua")) continue
                        val id = record.optLong("series_id").takeIf { it > 0 } ?: continue
                        val info = JSONObject(request(get("https://api.mangaupdates.com/v1/series/$id")))
                        if (!options.adult && (info.isNull("adult") || info.optBoolean("adult"))) continue
                        val title = string(record, "title") ?: continue
                        val cover = string(record.optJSONObject("image")?.optJSONObject("url"), "thumb")?.takeIf { it.startsWith("https://") }
                        val genres = objects(info.optJSONArray("genres")).mapNotNull { string(it, "genre") }
                            .map(::normalizedGenre).toSet()
                        if (options.excludedGenres.isNotEmpty() && genres.isEmpty()) continue
                        val aliases = objects(info.optJSONArray("associated")).mapNotNull { string(it, "title") }.toSet()
                        val authors = objects(info.optJSONArray("authors")).mapNotNull { string(it, "name") }.toSet()
                        val links = info.optJSONObject("links")
                        val ids = listOfNotNull(
                            externalWorkId(string(links, "mal"), "myanimelist.net", "mal"),
                            externalWorkId(string(links, "anilist"), "anilist.co", "anilist"),
                        ).toSet()
                        result += ExternalManga("mangaupdates:$id", catalog, title, cover, genres, aliases, authors, ids,
                            string(record, "type")?.uppercase(Locale.ROOT))
                    }
                }
                result.distinctBy { it.key }
            }
        }
                else -> emptyList()
            }
        } catch (e: CatalogHttpError) {
            if (e.code == 429) retryAt[catalog] = clock() + catalogCooldown(e.retrySeconds)
            throw e
        }
    }
}

internal fun externalWorkId(url: String?, host: String, prefix: String): String? {
    val uri = try { java.net.URI(url ?: return null) } catch (_: Exception) { return null }
    val actualHost = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (uri.scheme != "https" || actualHost !in setOf(host, "www.$host")) return null
    val id = Regex("^/manga/([0-9]+)(?:/|$)").find(uri.path.orEmpty())?.groupValues?.getOrNull(1) ?: return null
    return "$prefix:$id"
}

internal fun rankRecommendations(items: List<Manga>, tags: Set<String>, options: RecommendationOptions,
    entries: List<ShelfEntry>): List<Manga> {
    val excluded = entries.filter { (options.excludeLibrary && it.favorite) || (options.excludeRead && it.lastRead > 0) }
        .mapTo(hashSetOf()) { it.key }
    return items.distinctBy { it.source.name to it.id }.filter { manga ->
        val key = mangaKey(manga.source.name, manga.id)
        key !in excluded && key !in options.hidden &&
            (options.adult || manga.contentRating?.name != "ADULT") &&
            manga.tags.none { normalizedGenre(it.title) in options.excludedGenres }
    }.sortedByDescending { manga ->
        if (options.personal) manga.tags.count { normalizedGenre(it.title) in tags } else 0
    }
}
