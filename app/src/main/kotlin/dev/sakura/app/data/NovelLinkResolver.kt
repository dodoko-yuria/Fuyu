package dev.sakura.app.data

import dev.sakura.plugin.NovelSource
import dev.sakura.plugin.PluginIndexEntry
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class LinkMatch(val pluginId: String, val path: String, val name: String)
internal data class LinkSources(val installed: List<PluginIndexEntry>, val available: List<PluginIndexEntry>, val failedIndexes: Boolean)

/** LNReader exposes resolveUrl, not its inverse. Restrict candidates to a matching site and verify
 * the round trip before accepting a path; never search every source with the URL. */
internal class NovelLinkResolver(
    private val repo: PluginRepository,
    private val repos: SourceRepos,
    private val cache: NovelCache,
    private val library: LibraryRepository,
    private val history: HistoryRepository,
) {
    companion object {
        private val ranobeLibBookPath = Regex("/ru/book/([0-9]+--[^/]+)/?")
        private val slugPrefix = Regex("^[0-9]+--")
        private val slugSeparators = Regex("[-_\\s]+")
        private const val MAX_CATALOG_CANDIDATES = 24

        fun parse(value: String): HttpUrl? {
            val url = value.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() } ?: return null
            val builder = url.newBuilder().fragment(null)
            url.queryParameterNames.filter {
                it.startsWith("utm_", ignoreCase = true) || it.lowercase() in setOf("fbclid", "gclid", "yclid")
            }.forEach { builder.removeAllQueryParameters(it) }
            return builder.build()
        }
        private fun host(url: HttpUrl) = url.host.removePrefix("www.")
        private fun sameHost(a: HttpUrl, b: HttpUrl) = host(a) == host(b) &&
            (a.port == b.port || a.port == defaultPort(a) && b.port == defaultPort(b))
        private fun defaultPort(url: HttpUrl) = if (url.isHttps) 443 else 80
        private fun path(url: HttpUrl) = url.encodedPath.trimEnd('/').ifEmpty { "/" }
        private fun matches(site: HttpUrl, link: HttpUrl): Boolean {
            val prefix = path(site)
            return sameHost(site, link) && (prefix == "/" || path(link) == prefix || path(link).startsWith("$prefix/"))
        }
        private fun sameNovel(a: HttpUrl, b: HttpUrl): Boolean {
            if (!sameHost(a, b) || path(a) != path(b)) return false
            if (a.encodedQuery == b.encodedQuery) return true
            val names = a.queryParameterNames
            return names == b.queryParameterNames && names.all { a.queryParameterValues(it) == b.queryParameterValues(it) }
        }

        private fun ranobeLibSlug(sourceId: String, url: HttpUrl): String? {
            if (sourceId != "RLIB" || host(url) != "ranobelib.me") return null
            return ranobeLibBookPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
        }

        private fun novelIdentity(sourceId: String, url: HttpUrl): HttpUrl {
            if (ranobeLibSlug(sourceId, url) == null) return url
            return url.newBuilder().removeAllQueryParameters("from").removeAllQueryParameters("ui").build()
        }
    }

    suspend fun sources(link: HttpUrl): LinkSources = withContext(Dispatchers.IO) {
        val installed = repo.installed()
        fun matching(entries: List<PluginIndexEntry>) = entries.mapNotNull { entry ->
            parse(entry.site)?.takeIf { matches(it, link) }?.let { entry to it.encodedPath.length }
        }.distinctBy { it.first.id }.sortedByDescending { it.second }.map { it.first }
        val found = matching(installed)
        if (found.isNotEmpty()) return@withContext LinkSources(found, emptyList(), false)
        val available = mutableListOf<PluginIndexEntry>()
        val installedIds = installed.mapTo(HashSet()) { it.id }
        var failed = false
        for (index in repos.repos.value) {
            ensureActive()
            try { available += matching(repo.fetchIndex(index)).filterNot { it.id in installedIds } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
        LinkSources(emptyList(), available.distinctBy { it.id }, failed)
    }

    private suspend fun canonical(source: NovelSource, candidate: String, link: HttpUrl): Boolean {
        parse(candidate)?.let { return sameNovel(novelIdentity(source.meta.id, it), link) }
        return try {
            parse(source.resolveUrl(candidate, true))?.let { sameNovel(novelIdentity(source.meta.id, it), link) } == true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }

    suspend fun install(entry: PluginIndexEntry, link: HttpUrl) {
        require(parse(entry.site)?.let { matches(it, link) } == true)
        // Do not replace an installed plugin or install any plugin without the user's confirmation.
        if (repo.installed().none { it.id == entry.id }) repo.install(entry)
    }

    suspend fun resolve(entry: PluginIndexEntry, link: HttpUrl): LinkMatch? = withContext(Dispatchers.IO) {
        val source = repo.novelSource(entry.id)
        val site = parse(source.meta.site) ?: return@withContext null
        if (!matches(site, link)) return@withContext null
        val identity = novelIdentity(source.meta.id, link)
        val ranobeLibPath = ranobeLibSlug(source.meta.id, link)
        val ordered = ranobeLibPath?.let(::listOf) ?: candidates(entry, link, site)

        // Reuse cached canonical identities first, without a network request.
        for (candidate in ordered) {
            ensureActive()
            val old = cache.get(entry.id, candidate) ?: continue
            if (canonical(source, old.novel.path, identity)) return@withContext LinkMatch(entry.id, candidate, old.novel.name)
        }

        for (candidate in ordered) {
            ensureActive()
            if (!canonical(source, candidate, identity)) continue
            openCandidate(entry, source, candidate, identity)?.let { return@withContext it }
        }
        if (ordered.isEmpty() || ranobeLibPath != null) return@withContext null

        val candidate = findInCatalog(entry, source, link, identity, ordered.toSet()) ?: return@withContext null
        openCandidate(entry, source, candidate, identity)
    }

    private suspend fun findInCatalog(
        entry: PluginIndexEntry, source: NovelSource, link: HttpUrl, identity: HttpUrl, tried: Set<String>,
    ): String? {
        val query = catalogQuery(link) ?: return null
        val items = try {
            repo.searchPage(entry.id, query, page = 1).items
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        var match: String? = null
        for (candidate in items.asSequence().map { it.path }.filter { it.isNotBlank() && it !in tried }
            .distinct().take(MAX_CATALOG_CANDIDATES)) {
            currentCoroutineContext().ensureActive()
            if (!canonical(source, candidate, identity)) continue
            if (match != null) return null
            match = candidate
        }
        return match
    }

    private fun catalogQuery(link: HttpUrl): String? {
        val slug = link.pathSegments.lastOrNull { it.isNotBlank() } ?: return null
        val title = slug.replace(slugPrefix, "").replace(slugSeparators, " ").trim()
        return title.take(160).takeIf { it.length >= 3 && it.any(Char::isLetter) }
    }

    private suspend fun openCandidate(
        entry: PluginIndexEntry, source: NovelSource, candidate: String, identity: HttpUrl,
    ): LinkMatch? {
        try {
            val novel = source.parseNovel(candidate)
            ContentGuard.novel(novel)
            val path = novel.path
            if (path.isBlank() || (path != candidate && !canonical(source, path, identity))) return null
            val cached = cache.get(entry.id, path)
            if (cached != null) return LinkMatch(entry.id, path, cached.novel.name)
            currentCoroutineContext().ensureActive()
            if (novel.totalPages > 1) {
                cache.stageFirstPage(entry.id, path, novel, source.meta.imageHeaders)
            } else {
                if (novel.chapters.isEmpty() && library.state.value.items.any { it.pluginId == entry.id && it.path == path && it.chapterCount > 0 }) return null
                cache.put(entry.id, path, cache.identify(entry.id, path, novel), source.meta.imageHeaders)
            }
            return LinkMatch(entry.id, path, novel.name)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
    }

    private fun candidates(entry: PluginIndexEntry, link: HttpUrl, site: HttpUrl): List<String> {
        val relative = link.encodedPath.removePrefix(site.encodedPath.trimEnd('/')).trimStart('/')
        val query = link.encodedQuery?.let { "?$it" }.orEmpty()
        if (relative.isBlank() && query.isEmpty()) return emptyList()
        val urlPath = link.encodedPath + query
        val segments = relative.trimEnd('/').split('/')
        val candidates = linkedSetOf(relative + query, urlPath.trimStart('/'), urlPath, segments.last() + query)
        for (size in 2..minOf(3, segments.size)) {
            candidates += segments.takeLast(size).joinToString("/") + query
        }
        candidates += link.toString()
        val known = (library.state.value.items.filter { it.pluginId == entry.id }.map { it.path } +
            history.state.value.filter { it.pluginId == entry.id }.map { it.path }).toSet()
        return candidates.filter { it.isNotBlank() }.sortedBy { it !in known }
    }
}
