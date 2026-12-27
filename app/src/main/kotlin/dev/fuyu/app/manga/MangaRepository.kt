// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.Dispatchers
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
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
    val diagnostics = MangaDiagnostics(context)
    private val host = MangaParserContext(context, diagnostics)
    val sourceIcons = MangaSourceIcons(context, host)
    val downloads = MangaDownloads(context)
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
    val shelf = MangaShelf(context)
    val categories = LibraryCategories(context)
    val migration = MangaMigration(this)
    val backup = MangaBackup(context, shelf, categories, bookmarks, updates, overrides)

    val sources: List<ParserMangaSource> by lazy {
        host.parsers.sources.filter {
            !it.isBroken && it.contentType != ContentType.NOVEL && it.contentType != ContentType.BOOK
        }.sortedWith(compareBy({ it.locale }, { it.title.lowercase() }))
    }

    val revision: String get() = host.parsers.revision

    fun restore(entry: ShelfEntry): Manga? {
        val source = host.parsers.findSource(entry.source) ?: return null
        return entry.toManga(source)
    }

    data class CatalogPage(val manga: List<Manga>, val orders: List<SortOrder>, val order: SortOrder)

    suspend fun catalog(source: ParserMangaSource, offset: Int, query: String, requested: SortOrder?): CatalogPage =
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
            CatalogPage(parser.getList(offset, order, MangaListFilter(query = query.trim().ifEmpty { null })), orders, order)
        }

    suspend fun details(manga: Manga): Manga = withContext(Dispatchers.IO) {
        if (connectivity?.activeNetwork == null) downloads.details(manga)?.let { return@withContext it }
        try { host.parser(manga.source).getDetails(manga) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { downloads.details(manga) ?: throw e }
    }

    suspend fun pages(chapter: MangaChapter): List<MangaPage> = withContext(Dispatchers.IO) {
        downloads.pages(chapter) ?: host.parser(chapter.source).getPages(chapter).also { require(it.isNotEmpty()) { "No pages" } }
    }

    suspend fun download(manga: Manga, chapter: MangaChapter, progress: (Int, Int) -> Unit) {
        downloads.download(manga, chapter, pages(chapter), pageCache, progress)
    }

    suspend fun cacheSize(): Long = pageCache.size() + sourceIcons.size() + (coverLoader.diskCache?.size ?: 0L)
    suspend fun clearCache() {
        pageCache.clear()
        sourceIcons.clear()
        coverLoader.diskCache?.clear()
        coverLoader.memoryCache?.clear()
    }

    suspend fun resolveLink(url: String): Manga? = withContext(Dispatchers.IO) {
        host.resolveLink(url)
    }
}
