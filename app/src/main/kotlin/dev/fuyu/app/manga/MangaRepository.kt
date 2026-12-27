// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder

/** Source catalog, chapter loading, page cache and manga library. */
internal class MangaRepository(context: Context) {
    val context = context.applicationContext
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
    val diagnostics = MangaDiagnostics(context)
    private val host = MangaParserContext(context, diagnostics)
    private val detailsCache = MangaDetailsCache(
        java.io.File(context.cacheDir, "fuyu_title_details"), host.parsers::findSource,
    )
    val sourceIcons = MangaSourceIcons(context, host)
    val downloads = MangaDownloads(context)
    val downloadHistory = MangaDownloadHistory(context)
    val pageCache = MangaPageCache(context, host, downloads)
    val coverLoader: ImageLoader by lazy {
        ImageLoader.Builder(context.applicationContext).components {
            add(OkHttpNetworkFetcherFactory(callFactory = { host.httpClient }))
        }.build()
    }
    val overrides = MangaOverrides(context)
    val bookmarks = MangaBookmarks(context)
    val updates = MangaUpdates(context)
    val positions = MangaPositions(context)
    val readingStats = MangaReadingStats(context)
    val recommendationPreferences = MangaRecommendationPreferences(context)
    val recommendations = MangaRecommendations(host.httpClient)
    val readerPreferences = MangaReaderPreferences(context)
    val titlePreferences = MangaTitlePreferences(context)
    val catalogPreferences = MangaCatalogPreferences(context)
    val sourcePreferences get() = host.sourcePreferences
    val shelf = MangaShelf(context)
    val categories = LibraryCategories(context)
    val migration = MangaMigration(this)
    val backup = MangaBackup(context, shelf, categories, bookmarks, updates, overrides, readingStats)

    val sources: List<ParserMangaSource> by lazy {
        host.parsers.sources.filter {
            !it.isBroken && it.contentType != ContentType.NOVEL && it.contentType != ContentType.BOOK
        }.sortedWith(compareBy({ it.locale }, { it.title.lowercase() }))
    }

    val revision: String get() = host.parsers.revision

    fun sourceConfigKeys(source: ParserMangaSource) = host.configKeys(source)
    fun saveSourceConfig(source: ParserMangaSource, keys: List<org.koitharu.kotatsu.parsers.config.ConfigKey<*>>, values: Map<String, Any>) {
        sourcePreferences.save(source, keys, values)
        host.invalidateParser(source)
        detailsCache.invalidate(source.name)
        sourceIcons.invalidate(source)
    }
    fun resetSourceConfig(source: ParserMangaSource, keys: List<org.koitharu.kotatsu.parsers.config.ConfigKey<*>>) {
        sourcePreferences.reset(source, keys)
        host.invalidateParser(source)
        detailsCache.invalidate(source.name)
        sourceIcons.invalidate(source)
    }

    fun restore(entry: ShelfEntry): Manga? {
        val source = host.parsers.findSource(entry.source) ?: return null
        return entry.toManga(source)
    }

    data class CatalogPage(val manga: List<Manga>, val orders: List<SortOrder>, val order: SortOrder)

    suspend fun catalog(source: ParserMangaSource, offset: Int, query: String, requested: SortOrder?,
        filters: CatalogPreferences = CatalogPreferences()): CatalogPage =
        withContext(Dispatchers.IO) {
            val parser = host.parser(source)
            val orders = parser.availableSortOrders.toList()
            val order = when {
                requested != null && requested in orders -> requested
                query.isNotBlank() && SortOrder.RELEVANCE in orders -> SortOrder.RELEVANCE
                SortOrder.POPULARITY in orders -> SortOrder.POPULARITY
                SortOrder.UPDATED in orders -> SortOrder.UPDATED
                else -> orders.firstOrNull() ?: SortOrder.POPULARITY
            }
            val useFilters = query.isBlank() || parser.filterCapabilities.isSearchWithFiltersSupported
            CatalogPage(parser.getList(offset, order, filters.filter(source, query, useFilters)), orders, order)
        }

    suspend fun catalogFilterOptions(source: ParserMangaSource) = withContext(Dispatchers.IO) {
        val parser = host.parser(source)
        parser.getFilterOptions() to parser.filterCapabilities
    }

    suspend fun recommendationSeedTags(entry: ShelfEntry): Set<String> = withContext(Dispatchers.IO) {
        val manga = restore(entry) ?: return@withContext emptySet()
        details(manga).tags.mapTo(hashSetOf()) { normalizedGenre(it.title) }
    }

    suspend fun detailsSnapshot(manga: Manga): DetailsSnapshot? = withContext(Dispatchers.IO) {
        val session = host.sessionFingerprint(manga)
        detailsCache.snapshot(manga, session)?.takeIf { host.sessionFingerprint(manga) == session }
    }

    suspend fun detailsSession(manga: Manga): String = withContext(Dispatchers.IO) {
        host.sessionFingerprint(manga)
    }

    suspend fun details(manga: Manga, force: Boolean = false): Manga = withContext(Dispatchers.IO) {
        val session = host.sessionFingerprint(manga)
        if (!force) {
            detailsCache.snapshot(manga, session)?.takeIf { it.fresh(System.currentTimeMillis(), DETAILS_FRESH_MS) }?.let {
                if (host.sessionFingerprint(manga) == session) return@withContext it.manga
            }
            if (connectivity?.activeNetwork == null) {
                detailsCache.snapshot(manga, session)?.let {
                    if (host.sessionFingerprint(manga) == session) return@withContext it.manga
                }
                downloads.details(manga, session)?.let { return@withContext it }
            }
        }
        try {
            detailsCache.fetch(manga, session, force, { host.sessionFingerprint(manga) }) {
                host.parser(manga.source).getDetails(manga)
            }
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: SourceSessionChanged) { throw e }
        catch (e: Exception) { if (force) throw e else downloads.details(manga, session) ?: throw e }
    }

    fun invalidateDetails() = detailsCache.invalidate()

    suspend fun pages(chapter: MangaChapter): List<MangaPage> = withContext(Dispatchers.IO) {
        downloads.pages(chapter) ?: host.parser(chapter.source).getPages(chapter).also { require(it.isNotEmpty()) { "No pages" } }
    }

    fun hasNetwork(): Boolean = connectivity?.activeNetwork != null
    fun metered(): Boolean = connectivity?.isActiveNetworkMetered ?: true
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun awaitUnmeteredNetwork() {
        val manager = connectivity ?: error("Connectivity service unavailable")
        fun allowed(caps: NetworkCapabilities?) = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        callbackFlow {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (allowed(capabilities)) trySend(Unit)
                }
            }
            manager.registerDefaultNetworkCallback(callback)
            val current = manager.activeNetwork
            if (current != null && allowed(manager.getNetworkCapabilities(current))) trySend(Unit)
            awaitClose { manager.unregisterNetworkCallback(callback) }
        }.first()
    }
    fun preloadAllowed(policy: NetworkPolicy): Boolean = when (policy) {
        NetworkPolicy.ALWAYS -> true
        NetworkPolicy.UNMETERED, NetworkPolicy.ASK -> !metered()
        NetworkPolicy.NEVER -> false
    }

    suspend fun download(manga: Manga, chapter: MangaChapter, progress: (Int, Int) -> Unit) {
        val session = detailsSession(manga)
        val pages = pages(chapter)
        if (detailsSession(manga) != session) throw SourceSessionChanged()
        downloads.download(manga, chapter, pages, pageCache, session, progress)
    }

    data class CacheUsage(val pages: Long, val other: Long)
    suspend fun cacheUsage(): CacheUsage = CacheUsage(pageCache.size() + downloads.external.cacheSize(),
        sourceIcons.size() + detailsCache.size() + (coverLoader.diskCache?.size ?: 0L))
    suspend fun cacheSize(): Long = cacheUsage().let { it.pages + it.other }
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        detailsCache.clear()
        pageCache.clear()
        downloads.external.clearCache()
        sourceIcons.clear()
        coverLoader.diskCache?.clear()
        coverLoader.memoryCache?.clear()
    }

    suspend fun resolveLink(url: String): Manga? = withContext(Dispatchers.IO) {
        host.resolveLink(url)
    }
}
