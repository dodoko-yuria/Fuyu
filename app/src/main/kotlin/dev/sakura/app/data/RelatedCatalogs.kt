package dev.sakura.app.data

// Adapted from Tadami data/suggestions/sources (Apache-2.0).
// Only novel records are accepted. Provider calls share Sakura's cancellable transport.

import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import kotlinx.coroutines.delay

internal class RelatedCatalogs(private val response: suspend (String, Request) -> String, private val agent: String) {
    private fun get(url: String, accept: String = "application/json") =
        Request.Builder().url(url).header("User-Agent", agent).header("Accept", accept).build()
    private fun post(url: String, body: JSONObject) = Request.Builder().url(url)
        .header("User-Agent", agent).header("Accept", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull(a::optJSONObject)
    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() && it != "null" }
    private fun str(o: JSONObject?, key: String): String? =
        o?.takeUnless { it.isNull(key) }?.optString(key)?.trim()?.takeIf { it.isNotBlank() && it != "null" }

    private fun candidates(seed: SuggestionSeed) =
        seed.candidates.sortedByDescending { it.any { c -> c in 'a'..'z' || c in 'A'..'Z' } }.take(2)
    private fun best(seed: SuggestionSeed, rows: List<JSONObject>, names: (JSONObject) -> List<String>): JSONObject? =
        rows.map { it to SuggestionTitleResolver.best(seed, names(it)) }.filter { it.second >= 75 }.maxByOrNull { it.second }?.first

    private fun aniNames(o: JSONObject): List<String> {
        val title = o.optJSONObject("title")
        return (listOfNotNull(str(title, "english"), str(title, "romaji"), str(title, "native")) + strings(o.optJSONArray("synonyms"))).distinct()
    }
    private fun aniCard(o: JSONObject, adult: Boolean): CatalogNovel? {
        if (o.optString("format") != "NOVEL" || (!adult && (o.isNull("isAdult") || o.optBoolean("isAdult")))) return null
        val names = aniNames(o)
        val title = names.firstOrNull() ?: return null
        val id = o.optInt("id").takeIf { it > 0 } ?: return null
        return CatalogNovel("anilist:$id", "AniList", title, names,
            str(o.optJSONObject("coverImage"), "large")?.takeIf { it.startsWith("https://") },
            strings(o.optJSONArray("genres")).map(::canonicalGenre).toSet(), o.optDouble("averageScore", 0.0) / 10.0,
            o.optInt("popularity"), o.optJSONObject("startDate")?.optInt("year") ?: 0)
    }

    /** Adapted AniListRecommendationSource: resolve the seed, then select only novel recommendations. */
    suspend fun aniList(seed: SuggestionSeed, adult: Boolean): List<CatalogNovel> {
        val query = """
            query Recommendations(${'$'}search: String!) {
              Page(page:1,perPage:5) {
                media(search:${'$'}search,type:MANGA,format:NOVEL) {
                  id title { romaji english native } synonyms
                  recommendations(perPage:12) { nodes { mediaRecommendation {
                    id format isAdult title { romaji english native } synonyms
                    coverImage { large } genres averageScore popularity startDate { year }
                  } } }
                }
              }
            }
        """.trimIndent()
        for (candidate in candidates(seed)) {
            val payload = JSONObject().put("query", query).put("variables", JSONObject().put("search", candidate))
            val data = JSONObject(response("anilist", post("https://graphql.anilist.co", payload))).getJSONObject("data")
            val base = best(seed, objects(data.optJSONObject("Page")?.optJSONArray("media")), ::aniNames) ?: continue
            val result = objects(base.optJSONObject("recommendations")?.optJSONArray("nodes")).mapNotNull { node ->
                node.optJSONObject("mediaRecommendation")?.let { aniCard(it, adult) }
            }.map { SuggestionRanking.score(it, seed, SuggestionRanking.ANILIST) }
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    /** Adapted ShikimoriSimilarSource, including the donor's fail-closed censored-ID check. */
    suspend fun shikimori(seed: SuggestionSeed, adult: Boolean): List<CatalogNovel> {
        val endpoint = "https://shikimori.one/api/ranobe"
        fun names(o: JSONObject) = listOfNotNull(str(o, "name"), str(o, "russian"))
        for (candidate in candidates(seed)) {
            val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("search", candidate).addQueryParameter("limit", "5").build()
            val base = best(seed, objects(JSONArray(response("shikimori", get(url.toString())))), ::names) ?: continue
            val id = base.optInt("id").takeIf { it > 0 } ?: continue
            delay(350)
            var items = objects(JSONArray(response("shikimori", get("$endpoint/$id/similar")))).take(12)
            if (!adult && items.isNotEmpty()) {
                val ids = items.map { it.optInt("id") }.filter { it > 0 }
                if (ids.isEmpty()) continue
                val safeUrl = endpoint.toHttpUrl().newBuilder().addQueryParameter("ids", ids.joinToString(","))
                    .addQueryParameter("limit", "50").addQueryParameter("censored", "true").build()
                delay(350)
                val safe = objects(JSONArray(response("shikimori", get(safeUrl.toString())))).mapTo(hashSetOf()) { it.optInt("id") }
                items = items.filter { it.optInt("id") in safe }
            }
            val result = items.mapNotNull { o ->
                if (o.optString("kind") !in setOf("light_novel", "novel")) return@mapNotNull null
                val recId = o.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                val titles = names(o)
                val title = titles.firstOrNull() ?: return@mapNotNull null
                val raw = str(o.optJSONObject("image"), "original")
                val cover = raw?.let { if (it.startsWith("//")) "https:$it" else if (it.startsWith("/")) "https://shikimori.one$it" else it }
                    ?.takeIf { it.startsWith("https://") }
                SuggestionRanking.score(CatalogNovel("shikimori:$recId", "Shikimori", title, titles, cover,
                    objects(o.optJSONArray("genres")).mapNotNull { str(it, "name") }.map(::canonicalGenre).toSet(),
                    o.optDouble("score", 0.0), 0, str(o, "aired_on")?.take(4)?.toIntOrNull() ?: 0), seed, SuggestionRanking.EXTERNAL)
            }
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    /** Adapted NovelUpdatesSimilarSource. Only used when unclassified adult status is permitted. */
    suspend fun novelUpdates(seed: SuggestionSeed): List<CatalogNovel> {
        val base = "https://www.novelupdates.com"
        for (candidate in candidates(seed)) {
            val url = "$base/".toHttpUrl().newBuilder().addQueryParameter("s", candidate).addQueryParameter("post_type", "seriesplan").build()
            val doc = Jsoup.parse(response("novelupdates", get(url.toString(), "text/html")), base)
            val match = doc.select("div.search_title > a[href]").map { it to SuggestionTitleResolver.best(seed, listOf(it.text())) }
                .filter { it.second >= 75 }.maxByOrNull { it.second }?.first ?: continue
            val slug = nuSlug(match.absUrl("href")) ?: continue
            val page = Jsoup.parse(response("novelupdates", get("$base/series/$slug/", "text/html")), base)
            val html = page.body().html()
            val start = html.indexOf("Recommendations", ignoreCase = true)
            if (start < 0) continue
            val links = Jsoup.parseBodyFragment(html.substring(start), base).select("a[href]")
            val result = links.mapNotNull { link ->
                val relatedSlug = nuSlug(link.absUrl("href")) ?: return@mapNotNull null
                val title = link.text().trim()
                if (relatedSlug == slug || title.isBlank()) return@mapNotNull null
                SuggestionRanking.score(CatalogNovel("novelupdates:$relatedSlug", "NovelUpdates", title, listOf(title), null,
                    emptySet(), 0.0, 0, 0), seed, SuggestionRanking.EXTERNAL)
            }.distinctBy { it.key }.take(8)
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    private fun nuSlug(url: String): String? =
        runCatching { url.toHttpUrl() }.getOrNull()?.takeIf { it.host == "www.novelupdates.com" && it.pathSegments.firstOrNull() == "series" }
            ?.pathSegments?.getOrNull(1)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }

    /** Adapted MangaUpdatesSimilarSource. Validate every recommended record as Novel. */
    suspend fun mangaUpdates(seed: SuggestionSeed, adult: Boolean): List<CatalogNovel> {
        val base = "https://api.mangaupdates.com/v1/series"
        for (candidate in candidates(seed)) {
            val search = JSONObject(response("mangaupdates", post("$base/search",
                JSONObject().put("search", candidate).put("page", 1).put("perpage", 5))))
            val match = objects(search.optJSONArray("results")).mapNotNull { result ->
                val record = result.optJSONObject("record") ?: return@mapNotNull null
                if (record.optString("type") != "Novel") return@mapNotNull null
                record to SuggestionTitleResolver.best(seed, listOfNotNull(str(record, "title"), str(result, "hit_title")))
            }.filter { it.second >= 75 }.maxByOrNull { it.second }?.first ?: continue
            val id = match.optLong("series_id").takeIf { it > 0 } ?: continue
            delay(350)
            val detail = JSONObject(response("mangaupdates", get("$base/$id")))
            val recommendations = (objects(detail.optJSONArray("recommendations")) + objects(detail.optJSONArray("category_recommendations")))
                .sortedByDescending { it.optInt("weight") }.distinctBy { it.optLong("series_id") }.take(4)
            val result = mutableListOf<CatalogNovel>()
            for (rec in recommendations) {
                val recId = rec.optLong("series_id").takeIf { it > 0 && it != id } ?: continue
                delay(350)
                val info = JSONObject(response("mangaupdates", get("$base/$recId")))
                if (info.optString("type") != "Novel" || (!adult && (info.isNull("adult") || info.optBoolean("adult")))) continue
                val title = str(rec, "series_name") ?: continue
                val image = rec.optJSONObject("series_image")?.optJSONObject("url")
                val cover = (str(image, "thumb") ?: str(image, "original"))?.takeIf { it.startsWith("https://") }
                result.add(SuggestionRanking.score(CatalogNovel("mangaupdates:$recId", "MangaUpdates", title, listOf(title), cover,
                    emptySet(), 0.0, 0, 0), seed, SuggestionRanking.EXTERNAL))
            }
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }
}
