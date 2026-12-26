package dev.sakura.app.data

import android.content.Context
import dev.sakura.plugin.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import dev.sakura.plugin.PluginRepository
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class RecommendationOptions(
    val personal: Boolean = true,
    val excludeRead: Boolean = true,
    val excludeLibrary: Boolean = true,
    val adult: Boolean = false,
    val catalogs: Set<String> = setOf("anilist", "shikimori"),
    val genres: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val languages: Set<String> = emptySet(),
    val seedQueries: Boolean = false,
)

class RecommendationPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("sakura_recommendations", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(RecommendationOptions(
        prefs.getBoolean("personal", true), prefs.getBoolean("excludeRead", true),
        prefs.getBoolean("excludeLibrary", true), prefs.getBoolean("adult", false),
        prefs.getStringSet("catalogs", setOf("anilist", "shikimori")).orEmpty().toSet().intersect(setOf("anilist", "shikimori", "novelupdates", "mangaupdates", "sources")),
        prefs.getStringSet("genres", emptySet()).orEmpty().toSet(),
        prefs.getStringSet("hidden", emptySet()).orEmpty().toSet().take(500).toSet(),
        prefs.getStringSet("languages", emptySet()).orEmpty().toSet(), prefs.getBoolean("seedQueries", false)))
    val state = _state.asStateFlow()
    @Synchronized fun update(change: (RecommendationOptions) -> RecommendationOptions) {
        val s = change(_state.value).let { it.copy(hidden = it.hidden.toList().takeLast(500).toSet()) }
        prefs.edit().putBoolean("personal", s.personal).putBoolean("excludeRead", s.excludeRead)
            .putBoolean("excludeLibrary", s.excludeLibrary).putBoolean("adult", s.adult)
            .putStringSet("catalogs", s.catalogs).putStringSet("genres", s.genres)
            .putStringSet("hidden", s.hidden).putStringSet("languages", s.languages).putBoolean("seedQueries", s.seedQueries).apply()
        _state.value = s
    }
    fun hide(item: CatalogNovel) = update { it.copy(hidden = it.hidden + item.key) }
    fun reset() = update { it.copy(genres = emptySet(), hidden = emptySet()) }
}

data class CatalogNovel(
    val key: String, val catalog: String, val title: String, val aliases: List<String>,
    val cover: String?, val genres: Set<String>, val score: Double, val popularity: Int, val year: Int,
    val relevance: Double = 0.0, val sourceWeight: Double = 0.0,
    val pluginId: String? = null, val path: String? = null,
)

internal data class CatalogSnapshot(
    val items: List<CatalogNovel> = emptyList(),
    val failed: Set<String> = emptySet(),
    val catalogs: Set<String> = emptySet(),
    val adult: Boolean = false,
    val personalized: Boolean = false,
)

internal fun normalizedTitle(title: String): String =
    title.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

/** Canonical genre IDs allow local matches across Russian and English source metadata. */
internal fun canonicalGenre(value: String): String = when (value.trim().lowercase(Locale.ROOT)) {
    "экшен", "боевик", "боевые искусства", "action" -> "Action"
    "приключения", "adventure" -> "Adventure"
    "комедия", "юмор", "comedy" -> "Comedy"
    "драма", "drama" -> "Drama"
    "фэнтези", "фантастика", "fantasy" -> "Fantasy"
    "ужасы", "хоррор", "horror" -> "Horror"
    "детектив", "мистика", "mystery" -> "Mystery"
    "романтика", "романтический", "romance" -> "Romance"
    "научная фантастика", "sci-fi", "science fiction" -> "Sci-Fi"
    "повседневность", "slice of life" -> "Slice of Life"
    "сверхъестественное", "supernatural" -> "Supernatural"
    "триллер", "thriller" -> "Thriller"
    "психология", "psychological" -> "Psychological"
    else -> value.trim()
}

/** One recommendation pipeline. Personal seed queries require explicit opt-in; catalog calls do not use plugin cookies. */
internal class RecommendationRepository(context: Context, private val plugins: PluginRepository) {
    private val app = context.applicationContext
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private val cache = SuggestionCache(java.io.File(app.noBackupFilesDir, "recommendation_cache"))
    private val blockedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val related = NovelRelatedSuggestionCoordinator(plugins)
    private val userAgent = "Sakura/${app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "unknown"} (https://github.com/dodoko-yuria/Sakura)"
    private val catalogs = RelatedCatalogs(::response, userAgent)
    private val providerSlots = Semaphore(2)

    suspend fun load(options: RecommendationOptions, force: Boolean = false,
        seeds: List<SuggestionSeed> = emptyList()): CatalogSnapshot = withContext(Dispatchers.IO) {
        lock.withLock {
            val personalized = options.personal && options.seedQueries
            val activeSeeds = if (personalized) seeds.take(2) else emptyList()
            val requested = options.catalogs.filter {
                it in setOf("anilist", "shikimori") ||
                    personalized && activeSeeds.isNotEmpty() &&
                    (it == "mangaupdates" || options.adult && it in setOf("novelupdates", "sources"))
            }
            val sourceSignature = if ("sources" in requested) {
                try { plugins.installed().map { "${it.id}:${it.version}" }.sorted() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { emptyList<String>() }
            } else emptyList<String>()
            val results = supervisorScope {
                requested.map { provider ->
                    async {
                        providerSlots.withPermit {
                            val key = listOf(provider, options.adult, activeSeeds.map { it.cacheKey() },
                                options.genres.sorted(), options.languages.sorted(),
                                if (provider == "sources") sourceSignature else emptyList<String>()).joinToString("|")
                            val now = android.os.SystemClock.elapsedRealtime()
                            val wallNow = System.currentTimeMillis()
                            val previous = cache.get(key)?.takeIf { wallNow - it.at in 0L..604_800_000L }?.items.orEmpty()
                            if (cache.fresh(key, wallNow, force)) return@withPermit Triple(provider, previous, false)
                            if (now < (blockedUntil[provider] ?: 0L) || !cache.permit(key, now))
                                return@withPermit Triple(provider, previous, true)
                            val collected = mutableListOf<CatalogNovel>()
                            var failed = false
                            try {
                                val complete = withTimeoutOrNull(if (provider == "sources") 45_000L else 30_000L) {
                                    for (seed in activeSeeds) {
                                        try { collected += when (provider) {
                                            "anilist" -> catalogs.aniList(seed, options.adult)
                                            "shikimori" -> catalogs.shikimori(seed, options.adult)
                                            "mangaupdates" -> catalogs.mangaUpdates(seed, options.adult)
                                            "novelupdates" -> catalogs.novelUpdates(seed)
                                            "sources" -> if (seed.pluginId != dev.sakura.plugin.LocalNovelSource.ID &&
                                                (options.languages.isEmpty() || plugins.installedEntry(seed.pluginId)?.lang?.let { it in options.languages } == true))
                                                related.fetch(seed) else emptyList()
                                            else -> emptyList()
                                        } } catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { failed = true; AppLog.w("recommendations", "$provider seed: ${e.javaClass.simpleName}") }
                                    }
                                    if (collected.isEmpty()) collected += when (provider) {
                                        "anilist" -> aniList(options.adult, if (personalized) (options.genres + activeSeeds.flatMap { it.genres }).take(3) else emptyList())
                                        "shikimori" -> shikimori(options.adult)
                                        else -> emptyList()
                                    }
                                    true
                                } ?: false
                                failed = failed || !complete
                                val items = SuggestionRanking.deduplicate(collected + if (failed) previous else emptyList())
                                if (!failed) cache.put(key, wallNow, items)
                                Triple(provider, items, failed)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                AppLog.w("recommendations", "$provider: ${e.javaClass.simpleName}")
                                Triple(provider, SuggestionRanking.deduplicate(collected + previous), true)
                            }
                        }
                    }
                }.awaitAll()
            }
            CatalogSnapshot(SuggestionRanking.deduplicate(results.flatMap { it.second }),
                results.filter { it.third }.mapTo(linkedSetOf()) { it.first }, options.catalogs, options.adult, personalized)
        }
    }

    /** Consume the bounded body inside the cancellable callback, not after handing off the response. */
    private suspend fun response(provider: String, request: Request): String = suspendCancellableCoroutine { continuation ->
        if (android.os.SystemClock.elapsedRealtime() < (blockedUntil[provider] ?: 0L)) {
            continuation.resumeWithException(IOException("Catalog rate limited"))
            return@suspendCancellableCoroutine
        }
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val text = response.use { r ->
                        if (r.code == 429 || r.code == 503) {
                            val seconds = r.header("Retry-After")?.toLongOrNull() ?: 60L
                            blockedUntil[provider] = android.os.SystemClock.elapsedRealtime() + seconds.coerceIn(60L, 86400L) * 1000L
                        }
                        check(r.isSuccessful) { "Catalog HTTP ${r.code}" }
                        val source = (r.body ?: error("Missing catalog response")).source()
                        check(!source.request(2L * 1024 * 1024 + 1)) { "Catalog response too large" }
                        source.readUtf8()
                    }
                    if (continuation.isActive) continuation.resume(text)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

    private suspend fun aniList(adult: Boolean, genres: List<String> = emptyList()): List<CatalogNovel> {
        val filter = (if (adult) "" else ",isAdult:false") + (if (genres.isEmpty()) "" else ",genre_in:" + JSONArray(genres.map(::canonicalGenre).distinct()).toString())
        val query = """
            query {
              Page(page:1,perPage:40) {
                media(type:MANGA,format:NOVEL,sort:POPULARITY_DESC$filter) {
                  id format isAdult title { romaji english native } synonyms
                  coverImage { large } genres averageScore popularity startDate { year }
                }
              }
            }
        """.trimIndent()
        val request = Request.Builder().url("https://graphql.anilist.co")
            .header("User-Agent", userAgent).header("Accept", "application/json")
            .post(JSONObject().put("query", query).toString().toRequestBody("application/json".toMediaType())).build()
        val data = JSONObject(response("anilist", request)).getJSONObject("data").getJSONObject("Page").getJSONArray("media")
        return objects(data).mapNotNull { o ->
            if (o.optString("format") != "NOVEL" || (!adult && (o.isNull("isAdult") || o.optBoolean("isAdult")))) return@mapNotNull null
            val title = o.optJSONObject("title") ?: return@mapNotNull null
            val names = (listOfNotNull(str(title, "english"), str(title, "romaji"), str(title, "native")) + strings(o.optJSONArray("synonyms"))).distinct()
            val name = names.firstOrNull() ?: return@mapNotNull null
            val id = o.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
            CatalogNovel("anilist:$id", "AniList", name, names,
                str(o.optJSONObject("coverImage"), "large")?.takeIf { it.startsWith("https://") },
                strings(o.optJSONArray("genres")).map(::canonicalGenre).toSet(), o.optDouble("averageScore", 0.0) / 10.0,
                o.optInt("popularity"), o.optJSONObject("startDate")?.optInt("year") ?: 0)
        }
    }

    private suspend fun shikimori(adult: Boolean): List<CatalogNovel> {
        val base = "https://shikimori.one"
        val url = "$base/api/ranobe".toHttpUrl().newBuilder()
            .addQueryParameter("limit", "40").addQueryParameter("order", "popularity")
            .addQueryParameter("censored", (!adult).toString()).build()
        val request = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()
        val russian = dev.sakura.app.UiLanguage.wrap(app).resources.configuration.locales[0].language == "ru"
        return objects(JSONArray(response("shikimori", request))).mapNotNull { o ->
            if (o.optString("kind") !in setOf("light_novel", "novel")) return@mapNotNull null
            if (!adult && o.optBoolean("is_censored", false)) return@mapNotNull null
            val names = listOfNotNull(str(o, "russian"), str(o, "name")).distinct()
            val name = (if (russian) str(o, "russian") else str(o, "name")) ?: names.firstOrNull() ?: return@mapNotNull null
            val id = o.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
            val rawCover = str(o.optJSONObject("image"), "original")
            val cover = rawCover?.let { if (it.startsWith("//")) "https:$it" else if (it.startsWith("/")) base + it else it }?.takeIf { it.startsWith("https://") }
            CatalogNovel("shikimori:$id", "Shikimori", name, names, cover,
                objects(o.optJSONArray("genres")).mapNotNull { str(it, "name") }.map(::canonicalGenre).toSet(),
                o.optDouble("score", 0.0), 0, str(o, "aired_on")?.take(4)?.toIntOrNull() ?: 0)
        }
    }

    private fun str(o: JSONObject?, key: String): String? =
        o?.takeUnless { it.isNull(key) }?.optString(key)?.trim()?.takeIf { it.isNotBlank() && it != "null" }
    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull(a::optJSONObject)
    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() && it != "null" }
}
