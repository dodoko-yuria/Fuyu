// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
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
)

internal data class ExternalManga(val key: String, val catalog: String, val title: String, val cover: String?, val genres: Set<String>)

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
    private val prefs = context.getSharedPreferences("fuyu_recommendation_preferences", Context.MODE_PRIVATE)
    private fun load() = runCatching {
        val o = JSONObject(prefs.getString("settings", "{}") ?: "{}")
        fun set(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).mapTo(hashSetOf()) { a.getString(it) } }.orEmpty()
        RecommendationOptions(o.optBoolean("personal", true), o.optBoolean("library", true), o.optBoolean("read", true),
            o.optBoolean("adult"), o.optBoolean("share"), set("catalogs").intersect(setOf("AniList", "Shikimori", "MangaUpdates")),
            set("sources"), set("languages"), set("genres"), set("hidden"))
    }.getOrDefault(RecommendationOptions())
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()
    @Synchronized fun reload() { _state.value = load() }
    @Synchronized fun save(value: RecommendationOptions) {
        val o = JSONObject().put("personal", value.personal).put("library", value.excludeLibrary).put("read", value.excludeRead)
            .put("adult", value.adult).put("share", value.shareTitles)
        fun put(key: String, set: Set<String>) { o.put(key, JSONArray(set.toList())) }
        put("catalogs", value.catalogs); put("sources", value.sources); put("languages", value.languages)
        put("genres", value.excludedGenres); put("hidden", value.hidden.toList().takeLast(500).toSet())
        prefs.edit().putString("settings", o.toString()).apply()
        _state.value = load()
    }
    fun hide(key: String) = save(_state.value.copy(hidden = _state.value.hidden + key))
}

/** Public catalogs are contacted only when explicitly enabled. Title queries require a separate opt-in. */
internal class MangaRecommendations(client: OkHttpClient) {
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
                        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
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

    suspend fun load(catalog: String, options: RecommendationOptions, seeds: List<String>): List<ExternalManga> = when (catalog) {
        "AniList" -> {
            val query = """
                query {
                  Page(page:1,perPage:30) {
                    media(type:MANGA,format_in:[MANGA,ONE_SHOT],sort:POPULARITY_DESC${if (options.adult) "" else ",isAdult:false"}) {
                      id format isAdult title { english romaji native } coverImage { large } genres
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
                    strings(o.optJSONArray("genres")).map(::normalizedGenre).toSet())
            }
        }
        "Shikimori" -> {
            val url = "https://shikimori.one/api/mangas?limit=30&order=popularity" + if (options.adult) "" else "&censored=true"
            objects(JSONArray(request(get(url)))).mapNotNull { o ->
                if (o.optString("kind") !in setOf("manga", "manhwa", "manhua", "one_shot", "doujin", "other") ||
                    !options.adult && (o.optBoolean("is_censored") || o.optString("rating") in setOf("r_plus", "rx"))) return@mapNotNull null
                val name = string(o, "russian") ?: string(o, "name") ?: return@mapNotNull null
                val id = o.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                val raw = string(o.optJSONObject("image"), "original")
                val cover = raw?.let { if (it.startsWith("//")) "https:$it" else if (it.startsWith("/")) "https://shikimori.one$it" else it }
                    ?.takeIf { it.startsWith("https://") }
                ExternalManga("shikimori:$id", catalog, name, cover, objects(o.optJSONArray("genres")).mapNotNull {
                    string(it, "name")?.let(::normalizedGenre)
                }.toSet())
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
                        result += ExternalManga("mangaupdates:$id", catalog, title, cover, genres)
                    }
                }
                result.distinctBy { it.key }
            }
        }
        else -> emptyList()
    }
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
