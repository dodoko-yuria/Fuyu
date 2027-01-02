// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Source catalog, chapter loading, page cache and manga library. */
internal class MangaRepository(context: Context, private val networkEnabled: Boolean = true) {
    private fun sourceUrl(url: String, known: Set<String>, domain: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val target = normalizeSourceDomain(domain) ?: return url
        if (parsed.host !in known || parsed.host == target) return url
        return parsed.newBuilder().scheme("https").host(target).port(443).username("").password("").build().toString()
    }

    private fun knownDomains(source: ParserMangaSource, parser: org.koitharu.kotatsu.parsers.MangaParser): Set<String> =
        (parser.configKeyDomain.presetValues.toList() + sourcePreferences.previousDomains(source)).mapNotNull(::normalizeSourceDomain).toSet()
    val context = context.applicationContext
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
    val diagnostics = MangaDiagnostics(context)
    private val host = MangaParserContext(context, diagnostics)
    private val detailsCache = MangaDetailsCache(
        java.io.File(context.cacheDir, "fuyu_title_details"), host.parsers::findSource,
    )
    val publicSourceScores = SourceScores(context)
    val sourceIcons = MangaSourceIcons(context, host)
    val autoChapters = AutoChapterDownloads(context)
    fun clearAutoDownloadBaseline() = autoChapters.clear()
    val local = LocalMangaStore(context)
    val opds = dev.fuyu.app.manga.opds.OpdsService(context, local)
    val downloads = MangaDownloads(context)
    @Volatile var activeReadingKey: String? = null
    val downloadHistory = MangaDownloadHistory(context)
    val pageCache = MangaPageCache(context, host, downloads, local)
    val coverLoader: ImageLoader by lazy {
        ImageLoader.Builder(context.applicationContext).components {
            add(OkHttpNetworkFetcherFactory(callFactory = { host.httpClient }))
        }.build()
    }
    val overrides = MangaOverrides(context)
    val bookmarks = MangaBookmarks(context)
    val bookmarkThumbnails = BookmarkThumbnails(context)
    val updates = MangaUpdates(context)
    val staleTracks = StaleTracks(context)
    val positions = MangaPositions(context)
    val readingStats = MangaReadingStats(context)
    val recommendationPreferences = MangaRecommendationPreferences(context)
    val recommendations = MangaRecommendations(host.httpClient)
    val recommendationNetwork = RecommendationNetwork(context)
    suspend fun loadRecommendationCatalog(catalog: String, options: RecommendationOptions, seeds: List<String>): List<ExternalManga> =
        coroutineScope {
            val current = recommendationPreferences.state.value
            if (catalog !in current.catalogs || catalog !in options.catalogs) return@coroutineScope emptyList()
            val scope = this
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                recommendationPreferences.state.collect { value ->
                    if (catalog !in value.catalogs || catalog == "MangaUpdates" && options.shareTitles && !value.shareTitles)
                        scope.cancel(CancellationException("Catalog disabled"))
                }
            }
            try { recommendations.load(catalog, options, permittedSeeds(catalog, current, seeds)) }
            finally { watch.cancel() }
        }
    val readerPreferences = MangaReaderPreferences(context)
    val chapterSortPreferences = GlobalChapterSortPreferences(context)
    val titlePreferences = MangaTitlePreferences(context)
    val catalogPreferences = MangaCatalogPreferences(context)
    val sourcePreferences get() = host.sourcePreferences
    val shelf = MangaShelf(context)
    val categories = LibraryCategories(context)
    val migration = MangaMigration(this)
    val backup = MangaBackup(context, shelf, categories, positions, bookmarks, updates, overrides, readingStats,
        onRestored = { opds.reload() }) { sourceSelection }
    val periodicBackup = PeriodicBackup(context, backup)
    val canLoadSourceIcons get() = networkEnabled

    val sources: List<ParserMangaSource> by lazy {
        host.parsers.sources.filter {
            !it.isBroken && it.contentType != ContentType.NOVEL && it.contentType != ContentType.BOOK
        }.sortedWith(compareBy({ it.locale }, { it.title.lowercase() }))
    }
    val sourceSelection by lazy { MangaSourceSelection(context, sources) }
    val newSources by lazy { NewSources(context, sources) }
    init {
        clearRemovedShikimoriData(context)
        host.sourceAllowed = { source -> source !is ParserMangaSource || sourceSelection.isEnabled(source) }
    }

    private suspend fun <T : Any> sourceOperation(source: ParserMangaSource,
        valid: (T) -> Boolean = { true }, operation: suspend (org.koitharu.kotatsu.parsers.MangaParser) -> T): T {
        if (!sourceSelection.isEnabled(source)) throw SourceDisabled(source.name)
        try {
            if (!networkEnabled) throw java.io.IOException("Offline")
            val result = host.withMirror(source, hasNetwork(), valid, operation)
            sourceSelection.record(source.name, if (valid(result)) SourceHealth.AVAILABLE else SourceHealth.NO_DATA)
            return result
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            if (e !is SourceDisabled) sourceSelection.record(source.name, sourceFailure(e, hasNetwork()))
            throw e
        }
    }

    suspend fun probeSource(source: ParserMangaSource): SourceHealth = withContext(Dispatchers.IO) {
        try {
            sourceOperation(source, { it.isNotEmpty() }) { parser ->
                parser.getList(0, parser.availableSortOrders.firstOrNull() ?: SortOrder.POPULARITY,
                    MangaListFilter())
            }.let { if (it.isEmpty()) SourceHealth.NO_DATA else SourceHealth.AVAILABLE }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { sourceFailure(e, hasNetwork()) }
    }
    fun sourceDomain(source: ParserMangaSource): String = host.parser(source).domain
    fun supportsAuthor(source: ParserMangaSource, withQuery: Boolean): Boolean {
        val caps = host.parser(source).filterCapabilities
        return caps.isAuthorSearchSupported && (!withQuery || caps.isSearchWithFiltersSupported)
    }
    fun sourceAuthUrl(source: ParserMangaSource): String? =
        host.parser(source).authorizationProvider?.authUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    suspend fun sourceUsername(source: ParserMangaSource): String? = withContext(Dispatchers.IO) {
        host.parser(source).authorizationProvider?.let { if (it.isAuthorized()) it.getUsername() else null }
    }
    fun clearSourceSession(source: ParserMangaSource) {
        SourceSessionStore(context).clear(source.name, sourceDomain(source))
        host.invalidateParser(source)
        detailsCache.invalidate(source.name)
        sourceIcons.invalidate(source)
    }

    val revision: String get() = host.parsers.revision

    fun sourceConfigKeys(source: ParserMangaSource) =
        (listOf(host.parser(source).configKeyDomain) + host.configKeys(source)).distinctBy { it.key }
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
        if (entry.source == LocalMangaSource.name) return local.restore(entry)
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
            val manga = sourceOperation(source, { it.isNotEmpty() }) {
                it.getList(offset, order, filters.filter(source, query, useFilters))
            }
            CatalogPage(manga, orders, order)
        }

    suspend fun catalogFilterOptions(source: ParserMangaSource) = withContext(Dispatchers.IO) {
        if (!sourceSelection.isEnabled(source)) throw SourceDisabled(source.name)
        val parser = host.parser(source)
        parser.getFilterOptions() to parser.filterCapabilities
    }

    suspend fun recommendationSeedTags(entry: ShelfEntry): Set<String> = withContext(Dispatchers.IO) {
        val manga = restore(entry) ?: return@withContext emptySet()
        detailsSnapshot(manga)?.manga?.tags.orEmpty().mapTo(hashSetOf()) { normalizedGenre(it.title) }
    }

    private val relatedCache = android.util.LruCache<String, Pair<Long, List<Manga>>>(32)

    /** Source results and existing local metadata are optional and never delay the details screen. */
    suspend fun relatedManga(seed: Manga, options: RecommendationOptions): List<Manga> = withContext(Dispatchers.IO) {
        val source = seed.source as? ParserMangaSource
        val session = if (source != null) try { detailsSession(seed) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null } else "local"
        val key = mangaKey(seed.source.name, seed.id, session.orEmpty())
        val now = System.currentTimeMillis()
        val remote = relatedCache.get(key)?.takeIf { now >= it.first && now - it.first < 15 * 60_000L }?.second
            ?: if (source != null && session != null && sourceSelection.isEnabled(source) &&
                (!options.wifiOnly || recommendationNetwork.allowed(true))) {
                val found = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                    try { recommendationNetwork.guarded(options.wifiOnly) {
                        sourceOperation(source) { it.getRelatedManga(seed) }
                    } }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                }.orEmpty()
                if (detailsSession(seed) == session) relatedCache.put(key, now to found)
                found
            } else emptyList()
        val seedTags = seed.tags.mapTo(hashSetOf()) { normalizedGenre(it.title) }
        val local = if (seedTags.isEmpty()) emptyList() else shelf.entries.value.asSequence()
            .filter { it.key != mangaKey(seed.source.name, seed.id) }.take(50).toList().mapNotNull { entry ->
                val manga = restore(entry) ?: return@mapNotNull null
                val cached = detailsSnapshot(manga)?.manga ?: return@mapNotNull null
                cached.takeIf { it.tags.any { tag -> normalizedGenre(tag.title) in seedTags } }
            }
        (remote + local).distinctBy { mangaKey(it.source.name, it.id) }.filter { manga ->
            val id = mangaKey(manga.source.name, manga.id)
            id != mangaKey(seed.source.name, seed.id) && id !in options.hidden &&
                (options.adult || manga.contentRating?.name != "ADULT") &&
                (options.adult || (manga.source as? ParserMangaSource)?.contentType != ContentType.HENTAI) &&
                manga.tags.none { normalizedGenre(it.title) in options.excludedGenres }
        }.sortedByDescending { it.tags.count { tag -> normalizedGenre(tag.title) in seedTags } }.take(20)
    }

    suspend fun detailsSnapshot(manga: Manga): DetailsSnapshot? = withContext(Dispatchers.IO) {
        if (manga.source == LocalMangaSource) return@withContext null
        val session = host.sessionFingerprint(manga)
        detailsCache.snapshot(manga, session)?.takeIf { host.sessionFingerprint(manga) == session }
    }

    suspend fun detailsSession(manga: Manga): String = withContext(Dispatchers.IO) {
        if (manga.source == LocalMangaSource) "local:${manga.id}" else host.sessionFingerprint(manga)
    }

    suspend fun details(manga: Manga, force: Boolean = false): Manga = withContext(Dispatchers.IO) {
        if (manga.source == LocalMangaSource) return@withContext manga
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
                val source = manga.source as? ParserMangaSource ?: error("Unknown source")
                sourceOperation(source) { parser ->
                    val known = knownDomains(source, parser)
                    parser.getDetails(manga.copy(url = sourceUrl(manga.url, known, parser.domain),
                        publicUrl = sourceUrl(manga.publicUrl, known, parser.domain)))
                }
            }
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: SourceSessionChanged) {
            if (host.sessionFingerprint(manga) != session) return@withContext details(manga, force)
            throw e
        }
        catch (e: Exception) { if (force) throw e else downloads.details(manga, session) ?: throw e }
    }

    fun invalidateDetails() = detailsCache.invalidate()

    suspend fun pages(chapter: MangaChapter): List<MangaPage> = withContext(Dispatchers.IO) {
        if (chapter.source == LocalMangaSource) return@withContext local.pages(chapter)
        downloads.pages(chapter) ?: sourceOperation(chapter.source as ParserMangaSource, { it.isNotEmpty() }) { parser ->
            val known = knownDomains(chapter.source as ParserMangaSource, parser)
            parser.getPages(chapter.copy(url = sourceUrl(chapter.url, known, parser.domain)))
        }.also { require(it.isNotEmpty()) { "No pages" } }
    }

    suspend fun validateAlternative(candidate: Manga): AlternativeValidation {
        return try {
            kotlinx.coroutines.withTimeoutOrNull(45_000) {
                val manga = details(candidate, force = true)
                val chapter = manga.chapters.orEmpty().firstOrNull()
                    ?: return@withTimeoutOrNull AlternativeValidation(null, MatchFailure.NO_MATCH)
                val source = chapter.source as? ParserMangaSource
                    ?: return@withTimeoutOrNull AlternativeValidation(null, MatchFailure.ERROR)
                val pages = sourceOperation(source) { parser ->
                    val known = knownDomains(source, parser)
                    parser.getPages(chapter.copy(url = sourceUrl(chapter.url, known, parser.domain)))
                }
                val page = pages.firstOrNull() ?: return@withTimeoutOrNull AlternativeValidation(null, MatchFailure.NO_MATCH)
                pageCache.probe(page)
                AlternativeValidation(manga, MatchFailure.NONE)
            } ?: AlternativeValidation(null, MatchFailure.TIMEOUT)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { AlternativeValidation(null, migrationFailure(e)) }
    }

    fun hasNetwork(): Boolean = networkEnabled && connectivity?.activeNetwork != null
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

    private val downloadLocks = Array(32) { kotlinx.coroutines.sync.Mutex() }
    suspend fun download(manga: Manga, chapter: MangaChapter, progress: (Int, Int) -> Unit) {
        val key = mangaKey(manga.source.name, manga.id, chapter.id)
        downloadLocks[(key.hashCode() and Int.MAX_VALUE) % downloadLocks.size].withLock {
            if (downloads.entries.value.any { it.key == key }) return@withLock
            val session = detailsSession(manga)
            val pages = pages(chapter)
            if (detailsSession(manga) != session) throw SourceSessionChanged()
            downloads.download(manga, chapter, pages, pageCache, session, progress)
        }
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
