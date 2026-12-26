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
    private val host = MangaParserContext(context)
    val pageCache = MangaPageCache(context, host)
    val coverLoader: ImageLoader by lazy {
        ImageLoader.Builder(context.applicationContext).components {
            add(OkHttpNetworkFetcherFactory(callFactory = { host.httpClient }))
        }.build()
    }
    val positions = MangaPositions(context)
    val shelf = MangaShelf(context)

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

    suspend fun catalog(source: ParserMangaSource, offset: Int, query: String): List<Manga> =
        withContext(Dispatchers.IO) {
            val parser = host.parser(source)
            val orders = parser.availableSortOrders
            val order = when {
                query.isNotBlank() && SortOrder.RELEVANCE in orders -> SortOrder.RELEVANCE
                SortOrder.POPULARITY in orders -> SortOrder.POPULARITY
                SortOrder.UPDATED in orders -> SortOrder.UPDATED
                else -> orders.first()
            }
            parser.getList(offset, order, MangaListFilter(query = query.trim().ifEmpty { null }))
        }

    suspend fun details(manga: Manga): Manga = withContext(Dispatchers.IO) {
        host.parser(manga.source).getDetails(manga)
    }

    suspend fun pages(chapter: MangaChapter): List<MangaPage> = withContext(Dispatchers.IO) {
        host.parser(chapter.source).getPages(chapter).also { require(it.isNotEmpty()) { "No pages" } }
    }

    suspend fun resolveLink(url: String): Manga? = withContext(Dispatchers.IO) {
        host.resolveLink(url)
    }
}
