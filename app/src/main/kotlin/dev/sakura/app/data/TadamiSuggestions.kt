package dev.sakura.app.data

// Adapted from Tadami-Aniyomi-fork, data/suggestions (Apache-2.0).
// The source model, coroutine transport, cache ownership and bounds are Sakura-specific.

import dev.sakura.plugin.NovelItem
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class SuggestionSeed(
    val pluginId: String, val path: String, val title: String, val candidates: List<String>,
    val author: String?, val genres: List<String>, val version: String = "",
) {
    fun cacheKey(): String = listOf(pluginId, path, title, candidates.joinToString("\u0000"), author.orEmpty(),
        genres.joinToString("\u0000"), version).joinToString("\u0001")
}

/** The donor's Unicode-aware scoring, title cleanup and alias extraction. */
internal object SuggestionTitleResolver {
    private val volume = Regex("""(?i)\b(vol|volume|ch|chapter|season|part|book|tome|s\d+|том|часть|книга|глава|сезон|т)\b\s*\.?\s*\d+""")
    private val punctuation = Regex("""[^\p{L}\p{N}\s-]""")
    private val spaces = Regex("\\s+")
    private val original = Regex("""(?im)^(?:Original(?: Title)?|Оригинал|Оригинальное название|Romaji|Японское название)\s*:\s*([^\r\n]+)""")

    fun cleanTitle(title: String): String {
        var depth = 0
        val plain = buildString {
            for (char in title.lowercase(Locale.ROOT)) when (char) {
                '(', '[', '<', '{' -> depth++
                ')', ']', '>', '}' -> if (depth > 0) depth-- else Unit
                else -> if (depth == 0) append(char)
            }
        }
        return plain.replace(volume, " ").replace(punctuation, " ").trim().replace(spaces, " ")
    }

    fun scoreMatch(candidate: String, target: String): Int {
        val c = candidate.lowercase(Locale.ROOT).trim()
        val t = target.lowercase(Locale.ROOT).trim()
        if (c.isBlank() || t.isBlank()) return 0
        if (c == t) return 100
        if (c.startsWith(t) || t.startsWith(c)) return 75
        if (c.contains(t) || t.contains(c)) return 50
        val a = c.split(spaces).filter { it.length > 1 }.toSet()
        val b = t.split(spaces).filter { it.length > 1 }.toSet()
        if (a.isEmpty() || b.isEmpty()) return 0
        return (a.intersect(b).size.toDouble() / maxOf(a.size, b.size) * 50).toInt()
    }

    fun candidates(title: String, description: String?, path: String?, aliases: List<String> = emptyList()): List<String> =
        buildList {
            add(title)
            original.find(description.orEmpty())?.groupValues?.get(1)?.trim()?.let { add(it.trimEnd('.', ',', '"', '\'')) }
            path?.substringBefore('?')?.trimEnd('/')?.substringAfterLast('/')?.substringAfter("--")?.let { slug ->
                if (slug.any(Char::isLetter) && slug.any { it == '-' || it == '_' })
                    add(slug.replace('-', ' ').replace('_', ' '))
            }
            addAll(aliases)
        }.flatMap { raw -> listOf(raw.trim(), raw.replace(volume, " ").trim().replace(spaces, " ")) }
            .filter { it.isNotBlank() && it.length <= 240 }.distinct().take(8)

    fun best(seed: SuggestionSeed, names: List<String>): Int =
        seed.candidates.maxOfOrNull { candidate -> names.maxOfOrNull { scoreMatch(candidate, it) } ?: 0 } ?: 0

    fun identity(title: String): String = cleanTitle(title).filter(Char::isLetterOrDigit)
}

/** The donor's weighted ranking: provider weight times best title match, then provider priority. */
internal object SuggestionRanking {
    const val ANILIST = 1.0
    const val EXTERNAL = 0.9
    const val RELATED = 0.8
    const val TITLE = 0.6
    const val AUTHOR = 0.4
    const val GENRE = 0.3
    const val POPULAR = 0.1

    fun score(item: CatalogNovel, seed: SuggestionSeed, weight: Double): CatalogNovel =
        item.copy(relevance = weight * SuggestionTitleResolver.best(seed, item.aliases + item.title), sourceWeight = weight)

    fun deduplicate(items: List<CatalogNovel>): List<CatalogNovel> {
        val seen = mutableListOf<Set<String>>()
        val keys = hashSetOf<String>()
        return items.sortedWith(compareByDescending<CatalogNovel> { it.relevance }
            .thenByDescending { it.sourceWeight }.thenByDescending { !it.cover.isNullOrBlank() }
            .thenBy { if (it.sourceWeight > 0) it.title.length else 0 }).filter { item ->
            val names = (item.aliases + item.title).map(::normalizedTitle).filter(String::isNotBlank).toSet()
            if (item.key in keys || seen.any { it.intersect(names).size >= 2 }) false
            else { keys.add(item.key); seen.add(names); true }
        }
    }
}

/** Tadami's 24-hour provider cache, with bounded stale fallback for temporary failures. */
internal class SuggestionCache(private val storage: File? = null) {
    data class Entry(val at: Long, val items: List<CatalogNovel>)
    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private val attempts = LinkedHashMap<String, Long>(16, 0.75f, true)
    private fun file(key: String): File? = storage?.let { dir ->
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        File(dir, "$hash.json")
    }
    @Synchronized fun get(key: String): Entry? {
        cache[key]?.let { return it }
        val file = file(key) ?: return null
        if (!file.isFile || file.length() > 2L * 1024 * 1024) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val rows = root.getJSONArray("items")
            fun strings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }
            val items = (0 until minOf(rows.length(), 40)).map { i ->
                val row = rows.getJSONObject(i)
                fun optional(name: String) = row.optString(name).takeIf { !row.isNull(name) && it.isNotBlank() }
                CatalogNovel(row.getString("key"), row.getString("catalog"), row.getString("title"),
                    strings(row.getJSONArray("aliases")), optional("cover"), strings(row.getJSONArray("genres")).toSet(),
                    row.optDouble("score", 0.0), row.optInt("popularity"), row.optInt("year"),
                    row.optDouble("relevance", 0.0), row.optDouble("weight", 0.0), optional("pluginId"), optional("path"))
            }
            Entry(root.getLong("at"), items).also {
                cache[key] = it
                while (cache.size > 300) cache.remove(cache.keys.first())
            }
        }.getOrNull()
    }
    @Synchronized fun fresh(key: String, now: Long, force: Boolean): Boolean =
        get(key)?.let { now - it.at in 0L until (if (force) 60_000L else 86_400_000L) } == true
    @Synchronized fun permit(key: String, now: Long): Boolean {
        if (attempts[key]?.let { now - it < 60_000L } == true) return false
        attempts[key] = now
        while (attempts.size > 300) attempts.remove(attempts.keys.first())
        return true
    }
    @Synchronized fun put(key: String, now: Long, items: List<CatalogNovel>) {
        val bounded = items.take(40)
        cache[key] = Entry(now, bounded)
        while (cache.size > 300) cache.remove(cache.keys.first())
        val file = file(key) ?: return
        runCatching {
            val dir = file.parentFile ?: return@runCatching
            check(dir.isDirectory || dir.mkdirs())
            val rows = JSONArray(bounded.map { item ->
                JSONObject().put("key", item.key).put("catalog", item.catalog).put("title", item.title)
                    .put("aliases", JSONArray(item.aliases)).put("cover", item.cover ?: JSONObject.NULL)
                    .put("genres", JSONArray(item.genres.toList())).put("score", item.score)
                    .put("popularity", item.popularity).put("year", item.year).put("relevance", item.relevance)
                    .put("weight", item.sourceWeight).put("pluginId", item.pluginId ?: JSONObject.NULL)
                    .put("path", item.path ?: JSONObject.NULL)
            })
            val json = JSONObject().put("at", now).put("items", rows).toString()
            if (json.toByteArray(Charsets.UTF_8).size <= 2 * 1024 * 1024) writeAtomic(file, json)
            var retainedBytes = 0L
            dir.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }
                .sortedByDescending { it.lastModified() }.forEachIndexed { index, candidate ->
                    val size = candidate.length()
                    if (index >= 300 || now - candidate.lastModified() > 604_800_000L || retainedBytes + size > 32L * 1024 * 1024) candidate.delete()
                    else retainedBytes += size
                }
        }.onFailure { dev.sakura.plugin.AppLog.w("recommendations", "Cannot persist suggestion cache: ${it.javaClass.simpleName}") }
    }
}

/** Adaptation of the related-source coordinator and tiered novel search fallback. */
internal class NovelRelatedSuggestionCoordinator(private val plugins: PluginRepository) {
    suspend fun fetch(seed: SuggestionSeed): List<CatalogNovel> {
        val source = plugins.installedEntry(seed.pluginId) ?: return emptyList()
        val unique = linkedMapOf<String, CatalogNovel>()
        val seedNames = seed.candidates.map(SuggestionTitleResolver::identity).toSet()
        fun collect(items: List<NovelItem>, weight: Double, limit: Int) {
            var added = 0
            for (item in items.take(60)) {
                if (unique.size >= 20 || added >= limit) break
                if (item.path == seed.path || item.path in unique || item.name.isBlank() ||
                    SuggestionTitleResolver.identity(item.name) in seedNames) continue
                val match = SuggestionTitleResolver.best(seed, listOf(item.name))
                if (weight == SuggestionRanking.TITLE && match < 25) continue
                val publicCover = item.cover?.takeIf { url -> runCatching {
                    java.net.URI(url).let { it.scheme.equals("https", true) && it.host != null && it.userInfo == null }
                }.getOrDefault(false) }
                val card = CatalogNovel("source:${seed.pluginId}:${item.path}", source.name, item.name, listOf(item.name),
                    publicCover, emptySet(), 0.0, 0, 0, pluginId = seed.pluginId, path = item.path)
                unique[item.path] = SuggestionRanking.score(card, seed, weight)
                added++
            }
        }
        var successfulRequests = 0
        suspend fun request(block: suspend () -> List<NovelItem>?): List<NovelItem> {
            return try { withTimeoutOrNull(5_000) { block() }?.also { successfulRequests++ }.orEmpty() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        }
        collect(request { plugins.relatedNovels(seed.pluginId, seed.path) }, SuggestionRanking.RELATED, 20)
        if (unique.isNotEmpty()) return unique.values.toList()
        val exact = seed.candidates.take(2)
        val relaxed = exact.map { SuggestionTitleResolver.cleanTitle(it).split(' ').take(3).joinToString(" ") }
            .filter { it.length >= 6 && it !in exact }.distinct().take(1)
        val author = seed.author.orEmpty().split(',', ';').map(String::trim).filter { it.length in 2..120 }.take(1)
        val genres = seed.genres.flatMap { listOf(it) + MultilingualQueryHelper.genreVariants(it) }.distinct().take(2)
        val tiers = listOf(exact to SuggestionRanking.TITLE, relaxed to SuggestionRanking.TITLE,
            author to SuggestionRanking.AUTHOR, genres to SuggestionRanking.GENRE)
        for ((queries, weight) in tiers) for (query in queries) {
            if (unique.size >= 20) break
            delay(350)
            collect(request { plugins.recommendationSearch(seed.pluginId, query) }, weight, if (weight == SuggestionRanking.TITLE) 10 else 8)
        }
        if (unique.size < 8) collect(request { plugins.recommendationPopular(seed.pluginId) }, SuggestionRanking.POPULAR, 8)
        if (successfulRequests == 0) throw java.io.IOException("Source recommendations unavailable")
        return unique.values.toList()
    }
}

/** A bounded subset of Tadami's bidirectional genre dictionary. No automatic third-party translation. */
internal object MultilingualQueryHelper {
    private val genres = mapOf(
        "action" to listOf("экшен", "боевик"), "adventure" to listOf("приключения"),
        "comedy" to listOf("комедия"), "drama" to listOf("драма"),
        "fantasy" to listOf("фэнтези"), "mystery" to listOf("детектив", "мистика"),
        "psychological" to listOf("психология"), "romance" to listOf("романтика"),
        "sci-fi" to listOf("научная фантастика"), "slice of life" to listOf("повседневность"),
        "supernatural" to listOf("сверхъестественное"), "thriller" to listOf("триллер"),
        "horror" to listOf("ужасы", "хоррор"), "isekai" to listOf("исекай"),
        "cultivation" to listOf("культивация", "культивирование"), "litrpg" to listOf("литрпг", "рпг"),
        "historical" to listOf("исторический"), "time travel" to listOf("путешествие во времени"),
        "reincarnation" to listOf("реинкарнация"), "revenge" to listOf("месть"),
    )
    fun genreVariants(value: String): List<String> {
        val key = value.trim().lowercase(Locale.ROOT)
        return (genres[key].orEmpty() + genres.filterValues { key in it }.flatMap { (english, russian) ->
            listOf(english) + russian.filterNot { it == key }
        }).distinct()
    }
}
