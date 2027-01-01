// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import coil3.toBitmap
import coil3.request.allowHardware

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import android.net.Uri
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder

internal enum class MangaStage { SOURCES, CATALOG, DETAILS, READER, EDIT, MIGRATE }

internal data class MangaState(
    val stage: MangaStage = MangaStage.SOURCES,
    val source: ParserMangaSource? = null,
    val query: String = "",
    val catalog: List<Manga> = emptyList(),
    val offset: Int = 0,
    val hasMore: Boolean = false,
    val catalogOrders: List<SortOrder> = emptyList(),
    val catalogOrder: SortOrder? = null,
    val catalogPreferences: CatalogPreferences = CatalogPreferences(),
    val manga: Manga? = null,
    val chapter: MangaChapter? = null,
    val session: MangaReaderSession? = null,
    val pageIndex: Int = 0,
    val mode: MangaReaderMode = MangaReaderMode.LTR,
    val crop: Boolean = false,
    val display: ReaderDisplay = ReaderDisplay(),
    val alternatives: Boolean = false,
    val loading: Boolean = false,
    val checkingDetails: Boolean = false,
    val pendingDetails: Boolean = false,
    val refreshing: Boolean = false,
    val error: Throwable? = null,
)

internal data class PendingDownload(val manga: Manga, val chapters: List<MangaChapter>)
internal class MangaViewModel(
    private val repository: MangaRepository,
    private val detailsLoader: MangaDetailsLoader = MangaDetailsLoader(
        repository::detailsSession, repository::detailsSnapshot, repository::details, repository::hasNetwork,
    ),
) : ViewModel() {
    val periodicBackup get() = repository.periodicBackup
    val sources get() = repository.sources
    val sourceSelection get() = repository.sourceSelection
    val staleTracks get() = repository.staleTracks.stale
    val publicSourceScores get() = repository.publicSourceScores.state
    suspend fun refreshSourceScores() = repository.publicSourceScores.refresh()
    val newSources get() = repository.newSources
    suspend fun pinManga(manga: Manga) = FuyuShortcuts.pinManga(repository.context, repository, manga)
    suspend fun pinSource(source: ParserMangaSource) = FuyuShortcuts.pinSource(repository.context, repository, source)
    fun shortcutTarget(id: String): ShortcutTarget? {
        val target = FuyuShortcuts.target(repository.context, id) ?: return null
        val source = sources.find { it.name == target.source }
        if (source == null && target.source != LocalMangaSource.name) return null
        if (target.type == "recent" && !FuyuShortcuts.showRecent(repository.context)) return null
        if (target.type == "source") {
            if (source == null || FuyuShortcuts.hideAdult(repository.context) &&
                source.contentType == org.koitharu.kotatsu.parsers.model.ContentType.HENTAI) return null
            return target
        }
        if (target.type !in setOf("manga", "recent")) return null
        val old = target.entry ?: return null
        val current = repository.shelf.entries.value.find { it.key == old.key }
        if (target.requireShelf && current == null || target.type == "recent" && (current?.lastRead ?: 0) <= 0) return null
        val entry = current ?: old
        if (!shortcutAllowed(FuyuShortcuts.hideAdult(repository.context), entry.contentRating,
                source?.contentType == org.koitharu.kotatsu.parsers.model.ContentType.HENTAI)) return null
        return target.copy(entry = entry)
    }
    fun enableSource(name: String, enabled: Boolean = true) = sourceSelection.setEnabled(name, enabled)
    fun sourceDomain(source: ParserMangaSource) = repository.sourceDomain(source)
    fun supportsAuthor(source: ParserMangaSource, withQuery: Boolean) = repository.supportsAuthor(source, withQuery)
    fun sourceAuthUrl(source: ParserMangaSource) = repository.sourceAuthUrl(source)
    suspend fun sourceUsername(source: ParserMangaSource) = repository.sourceUsername(source)
    fun clearSourceSession(source: ParserMangaSource) = repository.clearSourceSession(source)
    suspend fun probeSource(source: ParserMangaSource) = repository.probeSource(source)
    val recommendationOptions = repository.recommendationPreferences.state
    fun saveRecommendations(options: RecommendationOptions) {
        val previous = repository.recommendationPreferences.state.value
        repository.recommendationPreferences.save(options)
        if (previous.notifications != options.notifications)
            RecommendationScheduler.schedule(repository.context, options.notifications)
    }
    fun takeRecommendation(token: String): RecommendationOffer? {
        val options = repository.recommendationPreferences.state.value
        val offer = RecommendationNotices(repository.context).take(token) ?: return null
        repository.context.getSystemService(android.app.NotificationManager::class.java)?.cancel(RecommendationScheduler.NOTIFICATION)
        if (!options.notifications || offer.key in options.hidden || offer.catalog != null && offer.catalog !in options.catalogs) return null
        val entry = offer.entry
        if (entry != null && entry.source != LocalMangaSource.name && entry.source !in sourceSelection.enabled.value) return null
        return offer
    }
    fun hideRecommendation(key: String) = repository.recommendationPreferences.hide(key)
    suspend fun recommendationSeedTags(entry: ShelfEntry) = repository.recommendationSeedTags(entry)
    suspend fun externalRecommendations(catalog: String, options: RecommendationOptions, seeds: List<String>) =
        if (catalog in repository.recommendationPreferences.state.value.catalogs &&
            catalog in options.catalogs) repository.loadRecommendationCatalog(catalog, options,
                if (options.shareTitles && repository.recommendationPreferences.state.value.shareTitles) seeds else emptyList())
        else emptyList()
    val recommendationNetwork get() = repository.recommendationNetwork
    suspend fun relatedManga(manga: Manga, options: RecommendationOptions) = repository.relatedManga(manga, options)
    val revision get() = repository.revision
    val coverLoader get() = repository.coverLoader
    private val _readerPreferences = MutableStateFlow(repository.readerPreferences.get())
    val readerPreferences = _readerPreferences.asStateFlow()
    fun setReaderPreferences(value: ReaderPreferences) {
        val previous = _readerPreferences.value
        repository.readerPreferences.save(value)
        _readerPreferences.value = value
        if (previous.autoDownload != value.autoDownload) repository.clearAutoDownloadBaseline()
        if (previous.autoCleanup != value.autoCleanup)
            DownloadCleanupScheduler.schedule(repository.context, value.autoCleanup)
        if (previous.updateHours != value.updateHours || previous.updateWifi != value.updateWifi ||
            previous.updateUnmetered != value.updateUnmetered || previous.updateCharging != value.updateCharging)
            MangaUpdateScheduler.schedule(repository.context, value, startup = false)
    }
    fun reloadReaderPreferences() {
        val restored = repository.readerPreferences.get()
        _readerPreferences.value = restored
        repository.recommendationPreferences.reload()
        MangaUpdateScheduler.schedule(repository.context, restored, startup = false)
        DownloadCleanupScheduler.schedule(repository.context, restored.autoCleanup)
    }
    fun titlePreferences(manga: Manga) = repository.titlePreferences.get(manga.source.name, manga.id)
    fun saveTitlePreferences(manga: Manga, value: TitlePreferences) =
        repository.titlePreferences.save(manga.source.name, manga.id, value)
    fun sourceConfigKeys(source: ParserMangaSource) = repository.sourceConfigKeys(source)
    fun sourceConfigValue(source: ParserMangaSource, key: org.koitharu.kotatsu.parsers.config.ConfigKey<*>) =
        repository.sourcePreferences.value(source, key)
    fun saveSourceConfig(source: ParserMangaSource, keys: List<org.koitharu.kotatsu.parsers.config.ConfigKey<*>>, values: Map<String, Any>) =
        repository.saveSourceConfig(source, keys, values)
    fun resetSourceConfig(source: ParserMangaSource, keys: List<org.koitharu.kotatsu.parsers.config.ConfigKey<*>>) =
        repository.resetSourceConfig(source, keys)
    suspend fun sourceIcon(source: ParserMangaSource) = repository.sourceIcons.load(source,
        repository.canLoadSourceIcons && sourceSelection.isEnabled(source))
    val overrides = repository.overrides.entries
    val entries = combine(repository.shelf.entries, overrides) { entries, values ->
        entries.map { repository.overrides.display(it, values) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, repository.shelf.entries.value.map {
        repository.overrides.display(it, overrides.value)
    })
    fun displayManga(manga: Manga, values: Map<String, MangaOverride>) = repository.overrides.display(manga, values)
    suspend fun importCover(uri: Uri) = repository.overrides.importCover(uri)
    suspend fun applyAlternativeCover(original: Manga, candidate: Manga) {
        val request = mangaCoverRequest(repository.context, candidate, true).newBuilder()
            .size(2048, 3072).allowHardware(false).build()
        val result = repository.coverLoader.execute(request) as? coil3.request.SuccessResult
            ?: error("Cover unavailable")
        val bitmap = result.image.toBitmap()
        val file = repository.overrides.importCover(bitmap)
        try {
            val key = mangaKey(original.source.name, original.id)
            repository.overrides.save(key, (overrides.value[key] ?: MangaOverride()).copy(coverFile = file))
        } finally { repository.overrides.deleteUnused(file) }
    }
    suspend fun applyCoverFile(original: Manga, uri: Uri) {
        val file = repository.overrides.importCover(uri)
        try {
            val key = mangaKey(original.source.name, original.id)
            repository.overrides.save(key, (overrides.value[key] ?: MangaOverride()).copy(coverFile = file))
        } finally { repository.overrides.deleteUnused(file) }
    }
    fun resetCover(original: Manga) {
        val key = mangaKey(original.source.name, original.id)
        val old = overrides.value[key] ?: return
        repository.overrides.save(key, old.copy(coverFile = null))
    }
    fun discardCover(name: String) = repository.overrides.deleteUnused(name)
    fun saveOverride(manga: Manga, value: MangaOverride) =
        repository.overrides.save(mangaKey(manga.source.name, manga.id), value)
    fun openEditor() { _state.update { it.copy(stage = MangaStage.EDIT) } }
    fun openMigration() { _state.update { it.copy(stage = MangaStage.MIGRATE, alternatives = false) } }
    fun openAlternatives() { _state.update { it.copy(stage = MangaStage.MIGRATE, alternatives = true) } }
    private var alternativeReturn: Pair<Manga, Boolean>? = null
    private data class RelatedReturn(val manga: Manga, val fromShelf: Boolean, val session: DetailsKey?)
    private val relatedReturns = mutableListOf<RelatedReturn>()
    fun openRelated(manga: Manga) {
        val original = _state.value.manga ?: return
        if (mangaKey(original.source.name, original.id) == mangaKey(manga.source.name, manga.id)) return
        relatedReturns += RelatedReturn(original, openedFromShelf, visibleSession)
        loadManga(manga, fromShelf = true)
    }
    fun openAlternative(manga: Manga) {
        val original = _state.value.manga ?: return
        alternativeReturn = original to openedFromShelf
        loadManga(manga, fromShelf = true)
    }
    val categories = repository.categories.state
    val backup get() = repository.backup
    val diagnostics get() = repository.diagnostics
    suspend fun cacheUsage() = repository.cacheUsage()
    suspend fun cacheSize() = repository.cacheSize()
    suspend fun clearCache() = repository.clearCache()
    fun invalidateDetails() = repository.invalidateDetails()
    fun finishMigration(manga: Manga) {
        openedFromShelf = true
        _state.update { it.copy(stage = MangaStage.DETAILS, manga = manga, error = null, loading = false) }
    }
    suspend fun validateAlternative(manga: Manga) = repository.validateAlternative(manga)
    suspend fun migrationDetails(manga: Manga) = repository.details(manga)
    fun migrationStatus(from: Manga, to: Manga, matches: List<ChapterMatch>) = repository.migration.status(from, to, matches)
    suspend fun migrate(from: Manga, to: Manga, matches: List<ChapterMatch>, move: Boolean) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repository.migration.execute(from, to, matches, move) }
    val batchPlanner by lazy {
        BatchMigrationPlanner(
            search = { source, title -> repository.catalog(source, 0, title, null).manga },
            details = { repository.details(it) }, restore = repository::restore,
        )
    }
    suspend fun applyBatch(row: BatchRow): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        require(row.confirmed && !row.needsGroups)
        val original = requireNotNull(row.original)
        val target = requireNotNull(row.target)
        require(target.chapters?.isNotEmpty() == true && original.source.name != target.source.name)
        val current = repository.shelf.entries.value
        if (current.none { it.key == row.entry.key && it.favorite } &&
            current.any { it.key == mangaKey(target.source.name, target.id) && it.favorite })
            return@withContext "moved"
        require(target.source.name in sourceSelection.enabled.value)
        val matches = row.matches
        val status = repository.migration.status(original, target, matches)
        val pageMarks = repository.bookmarks.entries.value.any { it.entry.key == row.entry.key && it.pageIndex != null }
        val uncertainPages = repository.positions.savedChapters(original).isNotEmpty()
        val move = status.canMove && !pageMarks && !uncertainPages && matches.none { it.byNumber }
        repository.migration.execute(original, target, matches, move)
        if (move) "moved" else "copied"
    }
    val downloads = repository.downloads.entries
    suspend fun previewCleanup(titleKey: String? = null): List<MangaDownload> =
        cleanupCandidates(repository.cleanupFacts(), titleKey)
    suspend fun cleanupRead(keys: Set<String>): CleanupResult = repository.runCleanup(keys, automatic = false)
    suspend fun removeDownloads(keys: Set<String>): CleanupResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        repository.removeDownloads(keys)
    }
    suspend fun availableDownloadCount(items: List<MangaDownload>) = repository.downloads.availableCount(items)
    suspend fun verifyDownloads() = repository.downloads.verifyIndex()
    private val _downloadFormat = MutableStateFlow(repository.downloads.format)
    val downloadFormat = _downloadFormat.asStateFlow()
    fun setDownloadFormat(value: DownloadFormat) { repository.downloads.format = value; _downloadFormat.value = value }
    fun downloadStorage() = repository.downloads.external.tree
    fun setDownloadStorage(uri: Uri?) = repository.downloads.external.setTree(uri)
    private val _movingDownloads = MutableStateFlow(false)
    val movingDownloads = _movingDownloads.asStateFlow()
    fun moveDownloads() {
        if (_movingDownloads.value || downloadJobs.isNotEmpty()) return
        _movingDownloads.value = true
        viewModelScope.launch {
            try {
                val failed = repository.downloads.moveStorage(downloadStorage()) { _, _ -> }
                if (failed > 0) _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_partial_failure, failed))
                else _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.storage_move_done))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed)) }
            finally { _movingDownloads.value = false }
        }
    }
    private val _tasks = MutableStateFlow<Map<String, MangaDownloadTask>>(emptyMap())
    val tasks = _tasks.asStateFlow()
    private val downloadJobs = mutableMapOf<String, Job>()
    private val downloadSlots = kotlinx.coroutines.sync.Semaphore(2)
    val downloadHistory = repository.downloadHistory.results
    private val _pendingDownloads = MutableStateFlow<List<PendingDownload>>(emptyList())
    val pendingDownloads = _pendingDownloads.asStateFlow()
    fun dismissPendingDownloads() { _pendingDownloads.value = emptyList() }
    fun confirmPendingDownloads() {
        val pending = _pendingDownloads.value
        _pendingDownloads.value = emptyList()
        pending.forEach { enqueueChapters(it.manga, it.chapters) }
    }
    val unfinishedDownloads = repository.downloadHistory.unfinished
    val downloadQueuePaused = repository.downloadHistory.queuePaused
    private val cancelledDownloads = mutableSetOf<String>()
    private val resumingDownloads = mutableSetOf<String>()

    fun pauseDownload(key: String) {
        val record = unfinishedDownloads.value.find { it.key == key } ?: return
        repository.downloadHistory.start(record.copy(status = "paused"))
        downloadJobs[key]?.cancel()
    }
    fun pauseDownloadQueue() {
        repository.downloadHistory.setQueuePaused(true)
        unfinishedDownloads.value.filter { it.status != "paused" }.forEach {
            repository.downloadHistory.start(it.copy(status = "queued"))
        }
        downloadJobs.values.toList().forEach { it.cancel() }
    }
    fun resumeDownloadQueue() {
        repository.downloadHistory.setQueuePaused(false)
        unfinishedDownloads.value.filter { resumeAfterQueuePause(it.status) }.forEach { resumeDownload(it.key) }
    }
    fun cancelAllDownloads() { unfinishedDownloads.value.map { it.key }.forEach(::cancelDownload) }
    fun clearCompletedDownloads() = repository.downloadHistory.clearCompleted()

    fun resumeDownload(key: String) {
        val record = unfinishedDownloads.value.find { it.key == key } ?: return
        if (!resumingDownloads.add(key)) return
        if (downloadQueuePaused.value) {
            repository.downloadHistory.start(record.copy(status = "queued"))
            resumingDownloads.remove(key)
            return
        }
        repository.downloadHistory.start(record.copy(status = "resuming"))
        viewModelScope.launch {
            try {
                downloadJobs[key]?.join()
                downloadJobs.remove(key)
                _tasks.update { it - key }
                if (unfinishedDownloads.value.none { it.key == key && it.status == "resuming" } || downloadQueuePaused.value) return@launch
                val manga = repository.restore(record.entry) ?: error("Source unavailable")
                val details = repository.details(manga)
                val chapter = details.chapters.orEmpty().find { it.id == record.chapterId } ?: error("Chapter unavailable")
                if (unfinishedDownloads.value.none { it.key == key && it.status == "resuming" } || downloadQueuePaused.value) return@launch
                val wait = _readerPreferences.value.downloads == NetworkPolicy.UNMETERED &&
                    (!repository.hasNetwork() || repository.metered())
                enqueueChapters(details, listOf(chapter), waitForNetwork = wait, restoring = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                val current = unfinishedDownloads.value.find { it.key == key }
                if (current?.status == "resuming") repository.downloadHistory.finish(current.copy(status = "failed", time = System.currentTimeMillis()))
                _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed))
            } finally { resumingDownloads.remove(key) }
        }
    }
    fun retryDownload(item: DownloadResult) {
        viewModelScope.launch {
            try {
                val manga = repository.restore(item.entry) ?: error("Source unavailable")
                val details = repository.details(manga)
                val chapter = details.chapters.orEmpty().find { it.id == item.chapterId } ?: error("Chapter unavailable")
                downloadChapters(details, listOf(chapter))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed)) }
        }
    }

    fun downloadChapters(manga: Manga, chapters: List<MangaChapter>) {
        if (chapters.isEmpty()) return
        if (_movingDownloads.value) {
            viewModelScope.launch { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed)) }
            return
        }
        val policy = _readerPreferences.value.downloads
        if ((!repository.hasNetwork() || repository.metered()) && policy != NetworkPolicy.ALWAYS) {
            if (policy == NetworkPolicy.ASK) _pendingDownloads.update { it + PendingDownload(manga, chapters) }
            else if (policy == NetworkPolicy.UNMETERED) enqueueChapters(manga, chapters, waitForNetwork = true)
            else viewModelScope.launch { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.download_network_blocked)) }
            return
        }
        enqueueChapters(manga, chapters)
    }

    private fun enqueueChapters(manga: Manga, chapters: List<MangaChapter>, waitForNetwork: Boolean = false, restoring: Boolean = false) {
        chapters.distinctBy { it.id }.forEach { chapter ->
            val key = mangaKey(manga.source.name, manga.id, chapter.id)
            if (key in downloadJobs || repository.downloads.entries.value.any { it.key == key } ||
                (!restoring && unfinishedDownloads.value.any { it.key == key })) return@forEach
            val task = MangaDownloadTask(key, ShelfEntry.from(manga, false, 0), chapter.title ?: chapter.numberString().orEmpty(),
                0, 0, chapter.id, waitingForNetwork = waitForNetwork)
            val record = DownloadResult(ShelfEntry.from(manga, false, 0), chapter.id, task.chapter,
                if (downloadQueuePaused.value) "queued" else "pending", System.currentTimeMillis())
            repository.downloadHistory.start(record)
            if (downloadQueuePaused.value) return@forEach
            _tasks.update { it + (key to task) }
            var started = false
            val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                started = true
                var outcome = "completed"
                try {
                    downloadSlots.withPermit {
                        if (waitForNetwork) {
                            repository.awaitUnmeteredNetwork()
                            _tasks.update { current -> current[key]?.let { current + (key to it.copy(waitingForNetwork = false)) } ?: current }
                        }
                        repository.download(manga, chapter) { done, total ->
                            _tasks.update { current -> current[key]?.let { current + (key to it.copy(done = done, total = total)) } ?: current }
                        }
                    }
                } catch (e: CancellationException) { outcome = "interrupted"; throw e }
                catch (_: Exception) { outcome = "failed"; _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed)) }
                finally {
                    val current = unfinishedDownloads.value.find { it.key == key }
                    val completed = repository.downloads.entries.value.any { it.key == key }
                    if (current != null && (completed || current.status !in setOf("paused", "queued"))) {
                        val status = when {
                            completed -> "completed"
                            key in cancelledDownloads -> "cancelled"
                            else -> outcome
                        }
                        repository.downloadHistory.finish(record.copy(status = status, time = System.currentTimeMillis()))
                    }
                }
            }
            downloadJobs[key] = job
            job.invokeOnCompletion {
                viewModelScope.launch {
                    if (!started) {
                        val current = unfinishedDownloads.value.find { it.key == key }
                        if (current?.status == "pending") repository.downloadHistory.finish(current.copy(
                            status = if (key in cancelledDownloads) "cancelled" else "interrupted"))
                    }
                    if (downloadJobs[key] === job) { downloadJobs.remove(key); _tasks.update { it - key } }
                    if (key in cancelledDownloads) {
                        repository.downloads.discardPartial(key)
                        cancelledDownloads.remove(key)
                    }
                }
            }
            job.start()
        }
    }

    fun downloadEntries(keys: Set<String>, mode: MangaDownloadMode, count: Int?) {
        viewModelScope.launch {
            var failed = 0
            repository.shelf.entries.value.filter { it.key in keys }.forEach { entry ->
                try {
                    val manga = repository.restore(entry) ?: error("Source unavailable")
                    val details = repository.details(manga)
                    val downloaded = repository.downloads.entries.value.filter { it.entry.key == entry.key }.mapTo(hashSetOf()) { it.chapterId }
                    val chapters = details.chapters.orEmpty().filter { chapter ->
                        when (mode) {
                            MangaDownloadMode.UNREAD, MangaDownloadMode.CUSTOM -> chapter.id !in entry.completedChapters
                            MangaDownloadMode.MISSING -> chapter.id !in downloaded
                            MangaDownloadMode.ALL -> true
                        }
                    }.let { if (mode == MangaDownloadMode.CUSTOM && count != null) it.take(count) else it }
                    downloadChapters(details, chapters)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed++ }
            }
            if (failed > 0) _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_partial_failure, failed))
        }
    }

    fun cancelDownload(key: String) {
        val record = unfinishedDownloads.value.find { it.key == key } ?: return
        cancelledDownloads.add(key)
        val job = downloadJobs[key]
        if (job != null) {
            // Cancellation takes precedence over an earlier pause.
            repository.downloadHistory.start(record.copy(status = "pending"))
            job.cancel()
        } else {
            repository.downloadHistory.finish(record.copy(status = "cancelled", time = System.currentTimeMillis()))
            repository.downloads.discardPartial(key)
            cancelledDownloads.remove(key)
        }
    }
    fun removeDownload(key: String) {
        if (_movingDownloads.value) return
        viewModelScope.launch {
            try {
                downloadJobs[key]?.cancel()
                downloadJobs[key]?.join()
                repository.downloads.remove(key)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed)) }
        }
    }

    val updates = repository.updates.events
    val bookmarks = repository.bookmarks.entries
    suspend fun bookmarkThumbnail(mark: MangaBookmark) = repository.bookmarkThumbnails.load(repository, mark)
    fun toggleBookmark(manga: Manga, chapter: MangaChapter) = repository.bookmarks.toggle(manga, chapter)
    private var readingAnchor: Pair<String, Float>? = null
    private data class OffsetTarget(val source: String, val manga: Long, val chapter: Long, val page: Long)
    private var offsetTarget: OffsetTarget? = null
    private var lastOffsetWrite = 0L
    private fun flushReaderOffset() {
        val target = offsetTarget ?: return
        val fraction = readingAnchor?.second ?: return
        repository.positions.saveOffset(target.source, target.manga, target.chapter, target.page, fraction)
        lastOffsetWrite = android.os.SystemClock.elapsedRealtime()
    }
    fun recordPageOffset(session: MangaReaderSession, index: Int, offset: Float) {
        val page = session.pageAt(index) ?: return
        val key = session.pageKey(index) ?: return
        val target = OffsetTarget(session.manga.source.name, session.manga.id, page.chapter.id, page.page.id)
        if (offsetTarget != null && offsetTarget != target) flushReaderOffset()
        val changed = offsetTarget != target
        offsetTarget = target
        readingAnchor = key to offset.coerceIn(0f, 1f)
        if (changed || android.os.SystemClock.elapsedRealtime() - lastOffsetWrite >= 500) flushReaderOffset()
    }
    fun readerOffset(session: MangaReaderSession, chapterId: Long, index: Int): Float {
        val global = session.pageIndex(chapterId, index) ?: return 0f
        val page = session.pageAt(global) ?: return 0f
        val key = session.pageKey(global)
        return readingAnchor?.takeIf { it.first == key }?.second ?:
            repository.positions.offset(session.manga.source.name, session.manga.id, chapterId, page.page.id)
    }
    fun togglePageBookmark(session: MangaReaderSession, chapterId: Long, index: Int) {
        val global = session.pageIndex(chapterId, index) ?: return
        val page = session.pageAt(global) ?: return
        val offset = readingAnchor?.takeIf { it.first == session.pageKey(global) }?.second ?: 0f
        repository.bookmarks.togglePage(session.manga, page, offset)
    }
    fun bookmarkOnPage(mark: MangaBookmark, session: MangaReaderSession, chapterId: Long, index: Int): Boolean {
        val ref = session.pageIndex(chapterId, index)?.let(session::pageAt) ?: return false
        return mark.entry.source == session.manga.source.name && mark.entry.id == session.manga.id &&
            mark.chapterId == chapterId && mark.pageIndex != null &&
            (mark.pageId?.let { it == ref.page.id } ?: (mark.pageIndex == index))
    }
    fun removeBookmark(key: String) = repository.bookmarks.remove(key)
    private val _bookmarkFallback = MutableStateFlow<MangaChapter?>(null)
    val bookmarkFallback = _bookmarkFallback.asStateFlow()
    fun answerBookmarkFallback(open: Boolean) {
        val chapter = _bookmarkFallback.value ?: return
        _bookmarkFallback.value = null
        if (open) openChapterAt(chapter, null, startAtBeginning = true)
    }

    fun openBookmark(mark: MangaBookmark): Boolean {
        val manga = repository.restore(mark.entry) ?: return false
        loadManga(manga, fromShelf = true) { details ->
            val chapter = details.chapters.orEmpty().find { it.id == mark.chapterId }
            if (chapter != null) openChapterAt(chapter, mark, startAtBeginning = true)
            else _messages.tryEmit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_chapter_missing))
        }
        return true
    }
    private val _messages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()
    private var updateJob: Job? = null

    suspend fun searchSource(source: ParserMangaSource, query: String) =
        repository.catalog(source, 0, query, null).manga

    suspend fun searchPage(source: ParserMangaSource, query: String, offset: Int, filters: CatalogPreferences = CatalogPreferences()) =
        repository.catalog(source, offset, query, null, filters).manga

    suspend fun resolveLink(url: String): Manga? = repository.resolveLink(url)


    fun continueSaved(entry: ShelfEntry): Boolean {
        val manga = restore(entry) ?: return false
        loadManga(manga, fromShelf = true) { resume(it) }
        return true
    }

    fun addFavorites(keys: Set<String>) {
        repository.shelf.entries.value.filter { it.key in keys && !it.favorite }.forEach { entry ->
            repository.restore(entry)?.let(repository.shelf::toggleFavorite)
        }
    }

    fun openExternal(manga: Manga) = loadManga(manga, fromShelf = true)
    val opds get() = repository.opds
    suspend fun acquireOpds(link: dev.fuyu.app.manga.opds.OpdsAcquisition, title: String, progress: (Long, Long) -> Unit) {
        val manga = repository.opds.acquire(link, title, progress)
        if (!repository.shelf.isFavorite(manga)) repository.shelf.toggleFavorite(manga)
    }
    fun localKind(id: Long): LocalKind? = repository.local.kind(id)

    fun importLocalFolder(tree: Uri) {
        viewModelScope.launch {
            try {
                var imported = 0
                var failed = 0
                for (uri in localFolderFiles(repository.context, tree)) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    try {
                        val manga = repository.local.import(uri)
                        if (!repository.shelf.isFavorite(manga)) repository.shelf.toggleFavorite(manga)
                        imported++
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed++ }
                }
                _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.folder_import_result, imported, failed))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.kt_import_failed)) }
        }
    }

    fun localBook(id: Long): LocalBook? = repository.local.book(id)
    fun localArchive(id: Long): java.io.File = repository.local.archive(id)

    fun importLocalArchive(uri: Uri) {
        viewModelScope.launch {
            try {
                val manga = repository.local.import(uri)
                if (!repository.shelf.isFavorite(manga)) repository.shelf.toggleFavorite(manga)
                _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.kt_imported))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.kt_import_failed)) }
        }
    }

    fun removeHistory(keys: Set<String>) = repository.shelf.removeHistory(keys)
    fun clearUpdates() = repository.updates.clear()

    fun setChaptersRead(manga: Manga, ids: Set<Long>, read: Boolean) {
        repository.shelf.setChapterRead(manga, ids, read)
    }

    fun markEntriesRead(keys: Set<String>, read: Boolean) {
        viewModelScope.launch {
            var failed = 0
            val entries = repository.shelf.entries.value.filter { it.key in keys }
            for (entry in entries) {
                try {
                    val manga = repository.restore(entry) ?: error("Source unavailable")
                    val details = repository.details(manga)
                    repository.shelf.setChapterRead(details, details.chapters.orEmpty().mapTo(hashSetOf()) { it.id }, read)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed++ }
            }
            if (failed > 0) _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_partial_failure, failed))
        }
    }

    fun checkUpdates() {
        if (updateJob?.isActive == true) return
        updateJob = viewModelScope.launch {
            _checking.value = true
            try {
                val result = repository.checkLibraryUpdates(_readerPreferences.value)
                if (result.failed > 0) _messages.emit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_partial_failure, result.failed))
            } finally { _checking.value = false }
        }
    }

    fun saveCategory(id: String?, name: String, sort: LibrarySort, visible: Boolean, tracking: Boolean = true) = repository.categories.save(id, name, sort, visible, tracking)
    fun deleteCategory(id: String) = repository.categories.delete(id)
    fun moveCategory(id: String, delta: Int) = repository.categories.move(id, delta)
    fun assignCategories(key: String, ids: Set<String>) = repository.categories.assign(key, ids)
    fun togglePin(category: String, key: String) = repository.categories.togglePin(category, key)
    fun setCategorySort(category: LibraryCategory, sort: LibrarySort) =
        repository.categories.save(category.id, category.name, sort, category.visible, category.tracking)
    private var openedFromShelf = false

    fun restore(entry: ShelfEntry): Manga? =
        repository.restore(repository.shelf.entries.value.find { it.key == entry.key } ?: entry)

    fun openSaved(entry: ShelfEntry): Boolean {
        val manga = restore(entry) ?: return false
        loadManga(manga, fromShelf = true)
        return true
    }

    /** Open an action only after the selected title has loaded successfully. */
    fun openStaleAlternative(entry: ShelfEntry): Boolean {
        val manga = restore(entry) ?: return false
        loadManga(manga, fromShelf = true) { _state.update { it.copy(stage = MangaStage.MIGRATE, alternatives = true) } }
        return true
    }

    fun openSavedAction(entry: ShelfEntry, stage: MangaStage): Boolean {
        require(stage == MangaStage.EDIT || stage == MangaStage.MIGRATE)
        val manga = restore(entry) ?: return false
        loadManga(manga, fromShelf = true) { _state.update { it.copy(stage = stage) } }
        return true
    }

    data class RemovalSnapshot(val entries: List<ShelfEntry>, val categories: CategoryState, val history: Boolean)
    fun removeEntries(keys: Set<String>, history: Boolean, deleteDownloads: Boolean): RemovalSnapshot {
        val snapshot = RemovalSnapshot(repository.shelf.entries.value.filter { it.key in keys },
            repository.categories.state.value, history)
        if (history) repository.shelf.removeHistory(keys) else keys.forEach(::removeFavorite)
        if (deleteDownloads) repository.downloads.entries.value.filter { it.entry.key in keys }.forEach { removeDownload(it.key) }
        return snapshot
    }
    fun undoRemoval(snapshot: RemovalSnapshot) {
        if (snapshot.history) repository.shelf.restoreHistory(snapshot.entries)
        else {
            repository.shelf.restoreFavorites(snapshot.entries)
            repository.categories.restoreMembership(snapshot.entries.mapTo(hashSetOf()) { it.key }, snapshot.categories)
        }
    }

    fun removeFavorite(key: String) {
        repository.shelf.removeFavorite(key)
        repository.categories.forget(key)
    }

    fun toggleFavorite(manga: Manga) {
        if (!repository.shelf.toggleFavorite(manga)) repository.categories.forget(mangaKey(manga.source.name, manga.id))
    }
    fun isFavorite(manga: Manga): Boolean = repository.shelf.isFavorite(manga)
    private val _state = MutableStateFlow(MangaState(
        mode = repository.positions.mode,
        crop = repository.positions.crop,
    ))
    val state = _state.asStateFlow()
    private var request: Job? = null
    private var generation = 0L
    private var visibleSession: DetailsKey? = null
    private val adjacentChapterLoads = mutableSetOf<Pair<MangaReaderSession, Long>>()

    private fun cancelRequest() {
        generation++
        request?.cancel()
        request = null
    }

    private fun perform(showLoading: Boolean = true, pendingDetails: Boolean = false, block: suspend () -> Unit) {
        cancelRequest()
        val token = generation
        _state.update { it.copy(loading = showLoading, checkingDetails = !showLoading, pendingDetails = pendingDetails, refreshing = false, error = null) }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) {
                    repository.diagnostics.record(_state.value.stage.toString(), level = DiagnosticLevel.ERROR, error = e)
                    _state.update { it.copy(error = e) }
                }
            } finally {
                if (token == generation) _state.update { it.copy(loading = false, checkingDetails = false, pendingDetails = false, refreshing = false) }
            }
        }
        request = job
        job.start()
    }

    fun openSource(source: ParserMangaSource) {
        cancelRequest()
        val saved = repository.catalogPreferences.get(source.name)
        _state.update { MangaState(stage = MangaStage.CATALOG, source = source, mode = it.mode, crop = it.crop,
            catalogOrder = SortOrder.entries.find { order -> order.name == saved.order }, catalogPreferences = saved) }
        fetchCatalog("", append = false)
    }

    fun search(query: String) {
        fetchCatalog(query.trim(), append = false)
    }

    fun setCatalogOrder(order: SortOrder) {
        if (order !in _state.value.catalogOrders) return
        val s = _state.value
        val saved = s.catalogPreferences.copy(order = order.name)
        s.source?.let { repository.catalogPreferences.save(it.name, saved) }
        _state.update { it.copy(catalogOrder = order, catalogPreferences = saved) }
        fetchCatalog(_state.value.query, append = false)
    }

    suspend fun catalogFilterOptions(source: ParserMangaSource) = repository.catalogFilterOptions(source)

    fun setCatalogFilters(value: CatalogPreferences) {
        val s = _state.value
        val source = s.source ?: return
        val order = s.catalogOrders.find { it.name == value.order } ?: s.catalogOrder
        val saved = value.copy(order = order?.name)
        repository.catalogPreferences.save(source.name, saved)
        _state.update { it.copy(catalogPreferences = saved, catalogOrder = order) }
        fetchCatalog(s.query, append = false)
    }

    fun loadMore() {
        val s = _state.value
        if (!s.loading && s.hasMore) fetchCatalog(s.query, append = true)
    }

    private fun fetchCatalog(query: String, append: Boolean) {
        val old = _state.value
        val source = old.source ?: return
        val offset = if (append) old.offset else 0
        if (!append) _state.update { it.copy(query = query, catalog = emptyList(), offset = 0, hasMore = false) }
        perform {
            val page = repository.catalog(source, offset, query, old.catalogOrder, old.catalogPreferences)
            val result = page.manga
            currentCoroutineContext().ensureActive()
            val previous = if (append) old.catalog else emptyList()
            val merged = (previous + result).distinctBy { it.source.name to it.id }
            _state.update {
                it.copy(catalog = merged, offset = offset + result.size,
                    catalogOrders = page.orders, catalogOrder = page.order,
                    hasMore = result.isNotEmpty() && merged.size > previous.size)
            }
        }
    }

    fun openManga(manga: Manga) = loadManga(manga, fromShelf = false)

    fun openRandomCatalog() {
        val s = _state.value
        if (s.loading || s.pendingDetails) return
        val ratings = s.catalogPreferences.ratings
        val chosen = randomCatalogItem(s.catalog) { ratings.isEmpty() || it.contentRating?.name?.let { name -> name in ratings } == true }
        if (chosen == null) _messages.tryEmit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.library_no_results))
        else openManga(chosen)
    }

    private fun loadManga(
        manga: Manga, force: Boolean = false, fromShelf: Boolean = openedFromShelf,
        afterLoaded: ((Manga) -> Unit)? = null,
    ) {
        val state = _state.value
        val same = state.stage == MangaStage.DETAILS &&
            state.manga?.source?.name == manga.source.name && state.manga.id == manga.id
        val previous = if (same) visibleSession?.let { key ->
            state.manga?.takeIf { it.chapters != null }?.let { key to it }
        } else null
        val brief = manga.copy(chapters = null, description = null)
        perform(showLoading = false, pendingDetails = !same) {
            var published = false
            try {
                detailsLoader.load(manga, force, previous) { event ->
                    when (event) {
                        is DetailsEvent.Loading -> {
                            published = true
                            openedFromShelf = fromShelf
                            visibleSession = null
                            _state.update { it.copy(stage = MangaStage.DETAILS, manga = brief, chapter = null,
                                session = null, loading = true, checkingDetails = false, pendingDetails = false) }
                        }
                        is DetailsEvent.Ready -> {
                            published = true
                            openedFromShelf = fromShelf
                            visibleSession = event.key
                            _state.update { it.copy(stage = MangaStage.DETAILS, manga = event.manga, chapter = null,
                                session = null, loading = false, checkingDetails = false, pendingDetails = false,
                                refreshing = event.refreshing, error = null) }
                            if (!event.refreshing) {
                                repository.shelf.refresh(event.manga)
                                afterLoaded?.invoke(event.manga)
                            }
                        }
                        is DetailsEvent.FailedRefresh -> {
                            _state.update { it.copy(refreshing = false) }
                            _messages.tryEmit(dev.fuyu.app.uiText(dev.fuyu.app.R.string.fuyu_operation_failed))
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (!published || e is SourceSessionChanged) {
                    openedFromShelf = fromShelf
                    visibleSession = null
                    _state.update { it.copy(stage = MangaStage.DETAILS, manga = brief, chapter = null, session = null,
                        loading = false, checkingDetails = false, pendingDetails = false, refreshing = false) }
                }
                throw e
            }
        }
    }

    /** Cancel a deferred navigation without leaving the screen that initiated it. */
    fun cancelDetailsCheck() {
        if (!_state.value.pendingDetails) return
        relatedReturns.lastOrNull()?.let { previous ->
            if (previous.manga.let { it.source.name to it.id } ==
                _state.value.manga?.let { it.source.name to it.id }) relatedReturns.removeAt(relatedReturns.lastIndex)
        }
        cancelRequest()
        _state.update { it.copy(checkingDetails = false, pendingDetails = false, loading = false) }
    }

    /** A browser can change cookies while a title is open. Recheck before showing it again. */
    fun browserClosed(onClose: () -> Unit) {
        viewModelScope.launch {
            val state = _state.value
            val token = generation
            val manga = state.manga
            if (manga != null && state.stage in setOf(MangaStage.DETAILS, MangaStage.READER)) {
                val session = try { repository.detailsSession(manga) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                if (token != generation || _state.value.stage != state.stage ||
                    _state.value.manga?.let { it.source.name to it.id } != (manga.source.name to manga.id)) {
                    onClose()
                    return@launch
                }
                if (session == null || visibleSession != DetailsKey(manga.source.name, manga.id, session)) {
                    visibleSession = null
                    _state.update { it.copy(manga = manga.copy(chapters = null, description = null), session = null) }
                    loadManga(manga, force = true)
                }
            }
            onClose()
        }
    }

    fun position(manga: Manga): MangaPosition? = repository.positions.get(manga.source.name, manga.id)

    fun resume(manga: Manga) {
        val last = position(manga)
        val chapters = manga.chapters.orEmpty()
        val chapter = chapters.firstOrNull { it.id == last?.chapterId } ?: chapters.firstOrNull() ?: return
        openChapter(chapter)
    }

    @Volatile private var preloadConsent: Boolean? = null
    private val _preloadPrompt = MutableStateFlow(false)
    val preloadPrompt = _preloadPrompt.asStateFlow()
    fun answerPreloadPrompt(allowed: Boolean) {
        preloadConsent = allowed
        _preloadPrompt.value = false
        if (allowed) viewModelScope.launch {
            val state = _state.value
            state.session?.preload(state.pageIndex)
        }
    }

    fun openChapter(chapter: MangaChapter) = openChapterAt(chapter, null, startAtBeginning = false)

    private fun openChapterAt(chapter: MangaChapter, bookmark: MangaBookmark?, startAtBeginning: Boolean) {
        val manga = _state.value.manga ?: return
        if (_state.value.stage != MangaStage.READER) { preloadConsent = null; _preloadPrompt.value = false }
        _state.value.session?.setVisible(emptyList())
        val options = titlePreferences(manga)
        val mode = MangaReaderMode.entries.find { it.name == options.readerMode } ?: repository.positions.mode
        _state.update { it.copy(stage = MangaStage.READER, chapter = chapter, session = null, pageIndex = 0,
            mode = mode, crop = options.crop ?: repository.positions.crop, display = options.display) }
        perform {
            val pages = repository.pages(chapter)
            currentCoroutineContext().ensureActive()
            require(pages.isNotEmpty()) { "Chapter has no pages" }
            val index = if (bookmark != null) {
                val resolved = bookmarkPageIndex(bookmark, pages.map { it.id })
                if (resolved == null) {
                    _state.update { it.copy(stage = MangaStage.DETAILS, session = null, chapter = null) }
                    _bookmarkFallback.value = chapter
                    return@perform
                }
                resolved
            } else if (startAtBeginning) 0 else
                repository.positions.page(manga.source.name, manga.id, chapter.id).coerceIn(pages.indices)
            val downloaded = repository.downloads.entries.value.any {
                it.key == mangaKey(manga.source.name, manga.id, chapter.id)
            }
            if (!downloaded && repository.hasNetwork() && repository.metered() &&
                _readerPreferences.value.preload == NetworkPolicy.ASK && preloadConsent == null) _preloadPrompt.value = true
            val session = MangaReaderSession(manga, chapter, pages, repository.pageCache) {
                val policy = _readerPreferences.value.preload
                if (policy == NetworkPolicy.ASK && repository.metered()) preloadConsent == true
                else repository.preloadAllowed(policy)
            }
            currentCoroutineContext().ensureActive()
            offsetTarget = null
            val ref = session.pageAt(index)
            val fraction = bookmark?.offset ?: ref?.let {
                repository.positions.offset(manga.source.name, manga.id, chapter.id, it.page.id)
            } ?: 0f
            readingAnchor = session.pageKey(index)?.let { it to fraction }
            repository.activeReadingKey = mangaKey(manga.source.name, manga.id, chapter.id)
            // Show the ready session immediately. Mode detection may load sample pages in the background.
            _state.update { it.copy(session = session, pageIndex = index, mode = mode) }
            if (options.readerMode == "AUTO" || (options.readerMode == null && readerAutoMode())) {
                val sizes = kotlinx.coroutines.withTimeoutOrNull(4_000) {
                    pages.indices.take(3).mapNotNull { i ->
                        try { session.load(i).let { it.width to it.height } }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                }.orEmpty()
                if (sizes.isNotEmpty()) {
                    val ratios = sizes.map { (w, h) -> if (w > 0) (h.toDouble() / w * 1000).toInt() else 0 }
                    val detected = detectReaderMode(1000, ratios)
                    if (detected != null) _state.update {
                        if (it.session === session && it.mode == mode && it.pageIndex == index) it.copy(mode = detected) else it
                    }
                }
            }
        }
    }

    val readingStats = repository.readingStats.entries
    fun recordReadingTime(manga: Manga, millis: Long) {
        repository.readingStats.record(manga, millis)
    }
    suspend fun clearReadingStats() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        repository.readingStats.clear()
    }
    suspend fun forgetReadingStats(key: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        repository.readingStats.forget(key)
    }
    suspend fun mergeReadingStats(from: String, to: String, title: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val shelf = repository.shelf.entries.value.associateBy { it.key }
            repository.readingStats.merge(from, to, title, shelf[from]?.completedChapters.orEmpty(), shelf[to]?.completedChapters.orEmpty())
        }

    fun selectPage(index: Int, completeOnLast: Boolean = true) {
        val state = _state.value
        val session = state.session ?: return
        val page = session.pageAt(index) ?: return
        val chapter = page.chapter
        repository.activeReadingKey = mangaKey(session.manga.source.name, session.manga.id, chapter.id)
        val lastPage = page.chapterIndex == session.chapterPageCount(chapter.id) - 1
        if (lastPage && completeOnLast) recordChapterCompletion(session, chapter)
        if (chapter.id == state.chapter?.id && page.chapterIndex == state.pageIndex &&
            repository.positions.get(session.manga.source.name, session.manga.id) == MangaPosition(chapter.id, page.chapterIndex)
        ) return
        repository.positions.save(session.manga.source.name, session.manga.id, chapter.id, page.chapterIndex)
        repository.shelf.markRead(session.manga, chapter.id, lastPage && completeOnLast)
        _state.update { it.copy(chapter = chapter, pageIndex = page.chapterIndex) }
    }

    private fun recordChapterCompletion(session: MangaReaderSession, chapter: MangaChapter) {
        val entry = repository.shelf.entries.value.find {
            it.source == session.manga.source.name && it.id == session.manga.id
        }
        val key = mangaKey(session.manga.source.name, session.manga.id)
        repository.readingStats.recordCompleted(key, session.manga.title, chapter.id, entry?.completedChapters.orEmpty())
        if (chapter.id !in entry?.completedChapters.orEmpty())
            repository.shelf.markRead(session.manga, chapter.id, completed = true)
    }

    fun completeChapter(chapterId: Long? = null) {
        val state = _state.value
        val session = state.session ?: return
        val chapter = session.content.value.chapters.firstOrNull {
            it.chapter.id == (chapterId ?: state.chapter?.id)
        }?.chapter ?: return
        recordChapterCompletion(session, chapter)
    }

    /** Keep adjacent chapters in the same Webtoon list so crossing a chapter boundary does not replace the reader. */
    fun preloadWebtoonNeighbor(session: MangaReaderSession, pageIndex: Int, direction: Int) {
        if (direction != -1 && direction != 1) return
        val state = _state.value
        if (state.stage != MangaStage.READER || state.mode != MangaReaderMode.WEBTOON || state.session !== session) return
        if (!session.canPreload()) return
        val current = session.pageAt(pageIndex)?.chapter ?: return
        val neighbors = chapterNeighbors(state.manga?.chapters.orEmpty(), current)
        val chapter = (if (direction < 0) neighbors.previous else neighbors.next) ?: return
        if (session.hasChapter(chapter.id)) return
        val key = session to chapter.id
        synchronized(adjacentChapterLoads) {
            if (!adjacentChapterLoads.add(key)) return
        }
        viewModelScope.launch {
            try {
                val pages = repository.pages(chapter)
                val latest = _state.value
                if (latest.session === session && latest.mode == MangaReaderMode.WEBTOON &&
                    !session.hasChapter(chapter.id)
                ) {
                    if (direction < 0) session.prepend(chapter, pages) else session.append(chapter, pages)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repository.diagnostics.record("reader-adjacent", level = DiagnosticLevel.WARN, error = e)
            } finally {
                synchronized(adjacentChapterLoads) { adjacentChapterLoads.remove(key) }
            }
        }
    }

    fun adjacentChapter(delta: Int): MangaChapter? {
        val s = _state.value
        val chapter = s.chapter ?: return null
        val neighbors = chapterNeighbors(s.manga?.chapters.orEmpty(), chapter)
        return when (delta) {
            -1 -> neighbors.previous
            1 -> neighbors.next
            else -> null
        }
    }

    fun setMode(mode: MangaReaderMode) {
        val state = _state.value
        val manga = state.manga
        if (state.stage == MangaStage.READER && manga != null)
            saveTitlePreferences(manga, titlePreferences(manga).copy(readerMode = mode.name))
        else repository.positions.mode = mode
        _state.update { it.copy(mode = mode) }
    }

    fun setReaderDisplay(display: ReaderDisplay) {
        val manga = _state.value.manga ?: return
        saveTitlePreferences(manga, titlePreferences(manga).copy(display = display))
        _state.update { it.copy(display = display) }
    }
    fun readerAutoMode() = repository.positions.autoMode && !repository.positions.hasMode
    fun setReaderAutoMode() {
        val manga = _state.value.manga ?: return
        saveTitlePreferences(manga, titlePreferences(manga).copy(readerMode = "AUTO"))
    }
    fun setGlobalReaderAutoMode() { repository.positions.resetMode() }

    fun toggleCrop() {
        val state = _state.value
        val enabled = !state.crop
        val manga = state.manga
        if (state.stage == MangaStage.READER && manga != null)
            saveTitlePreferences(manga, titlePreferences(manga).copy(crop = enabled))
        else repository.positions.crop = enabled
        _state.update { it.copy(crop = enabled) }
    }

    fun resetTitleReader() {
        val manga = _state.value.manga ?: return
        saveTitlePreferences(manga, titlePreferences(manga).copy(readerMode = null, crop = null, display = ReaderDisplay()))
        _state.update { it.copy(mode = repository.positions.mode, crop = repository.positions.crop, display = ReaderDisplay()) }
    }

    fun refreshDetails() { _state.value.manga?.let { loadManga(it, force = true) } }

    fun retry() {
        val s = _state.value
        when (s.stage) {
            MangaStage.SOURCES -> Unit
            MangaStage.CATALOG -> fetchCatalog(s.query, append = s.catalog.isNotEmpty())
            MangaStage.DETAILS -> s.manga?.let { loadManga(it, force = true) }
            MangaStage.READER -> s.chapter?.let(::openChapter)
            MangaStage.EDIT, MangaStage.MIGRATE -> Unit
        }
    }

    /** Returns false only at the source-list root, allowing the host navigator to go back. */
    fun back(): Boolean {
        val s = _state.value
        if (s.pendingDetails) { cancelDetailsCheck(); return true }
        if (s.stage == MangaStage.DETAILS) {
            alternativeReturn?.let { (original, fromShelf) ->
                alternativeReturn = null
                openedFromShelf = fromShelf
                _state.update { it.copy(manga = original, stage = MangaStage.DETAILS, alternatives = false,
                    error = null, loading = false, refreshing = false, chapter = null, session = null) }
                return true
            }
            if (relatedReturns.isNotEmpty()) {
                val original = relatedReturns.removeAt(relatedReturns.lastIndex)
                cancelRequest()
                openedFromShelf = original.fromShelf
                visibleSession = original.session
                _state.update { it.copy(manga = original.manga, stage = MangaStage.DETAILS, error = null,
                    loading = false, checkingDetails = false, pendingDetails = false, refreshing = false, chapter = null, session = null) }
                return true
            }
        }
        cancelRequest()
        if (s.stage == MangaStage.READER) { flushReaderOffset(); offsetTarget = null }
        s.session?.setVisible(emptyList())
        repository.activeReadingKey = null
        _preloadPrompt.value = false
        val stage = when (s.stage) {
            MangaStage.SOURCES -> return false
            MangaStage.CATALOG -> MangaStage.SOURCES
            MangaStage.DETAILS -> if (openedFromShelf) MangaStage.SOURCES else MangaStage.CATALOG
            MangaStage.READER, MangaStage.EDIT, MangaStage.MIGRATE -> MangaStage.DETAILS
        }
        _state.update { it.copy(stage = stage, alternatives = false, session = null, chapter = null, loading = false, checkingDetails = false, pendingDetails = false, refreshing = false, error = null,
            mode = repository.positions.mode, crop = repository.positions.crop) }
        return true
    }

    override fun onCleared() {
        flushReaderOffset()
        _state.value.session?.setVisible(emptyList())
        repository.activeReadingKey = null
        super.onCleared()
    }
    init {
        // Pending work remains resumable after process death. Explicit pauses survive unchanged.
        repository.downloadHistory.interrupted().filter { it.status == "pending" }.forEach {
            repository.downloadHistory.start(it.copy(status = "interrupted"))
        }
    }

}
