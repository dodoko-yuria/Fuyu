package dev.sakura.app.ui.reader

import dev.sakura.app.uiText
import dev.sakura.app.R

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sakura.app.data.BookmarkRepository
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.ChapterTranslator
import dev.sakura.app.data.ContentGuard
import dev.sakura.app.data.TranslationFailure
import dev.sakura.app.data.Notifier
import dev.sakura.app.data.TranslationBlocks
import dev.sakura.app.data.TranslationCache
import dev.sakura.app.data.StoredTranslation
import dev.sakura.app.data.withChapterContext
import dev.sakura.app.data.TranslationPrefs
import dev.sakura.app.data.HistoryItem
import dev.sakura.app.data.HistoryRepository
import dev.sakura.app.data.LibraryRepository
import dev.sakura.app.data.NovelCache
import dev.sakura.app.data.loadChapterPages
import dev.sakura.app.data.PositionRepository
import dev.sakura.app.data.ReadPosition
import dev.sakura.app.data.ReaderPrefs
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.ChapterItem
import dev.sakura.plugin.NovelSource
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

data class ReaderState(
    val title: String = "",
    val novelTitle: String = "",
    val blocks: List<Block> = emptyList(),
    val rawHtml: String = "",
    val baseUrl: String = "",
    val needsWebView: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val prevPath: String? = null,
    val nextPath: String? = null,
    val imageHeaders: Map<String, String> = emptyMap(),
    /** Все главы романа (для списка глав) и номер текущей с 1; 0 — неизвестно. */
    val chapters: List<ChapterItem> = emptyList(),
    val chapterNumber: Int = 0,
    val chapterTotal: Int = 0,
    /** Путь открытой главы — чтобы выделить её в списке глав. */
    val chapterPath: String = "",
    /** Состояние текущей главы для меню ⋮: закладка, скачана, скачивается. */
    val bookmarked: Boolean = false,
    val downloaded: Boolean = false,
    val downloading: Boolean = false,
    /** Скачанные иллюстрации главы: адрес картинки -> путь к файлу. */
    val localImages: Map<String, String> = emptyMap(),
    /** Переведённая глава (тот же порядок блоков, что у blocks) или null, если показан оригинал. */
    val translated: List<Block>? = null,
    /** Что делает переводчик сейчас (для подписи на экране); null — не работает. */
    val translating: String? = null,
    val translationPhase: dev.sakura.app.data.TranslationPhase? = null,
    /** Показан ли перевод (true) или оригинал (false). Сам перевод остаётся в translated. */
    val showTranslation: Boolean = false,
    val translationDone: Int = 0,
    val translationTotal: Int = 0,
    val translationError: String? = null,
    val translationFromCache: Boolean = false,
    val translationAttempted: Boolean = false,
    val legacyTranslation: Boolean = false,
)

class ReaderViewModel(
    handle: SavedStateHandle,
    private val repo: PluginRepository,
    private val cache: NovelCache,
    private val library: LibraryRepository,
    private val history: HistoryRepository,
    private val positions: PositionRepository,
    private val bookmarks: BookmarkRepository,
    private val downloads: ChapterDownloads,
    private val translator: ChapterTranslator,
    private val translationPrefs: TranslationPrefs,
    private val translationCache: TranslationCache,
    private val notifier: Notifier,
    val prefs: ReaderPrefs,
    private val readingStats: dev.sakura.app.data.ReadingStats,
) : ViewModel() {
    private val pluginId: String = checkNotNull(handle["pluginId"])
    val isLocal: Boolean get() = pluginId == dev.sakura.plugin.LocalNovelSource.ID
    private val novelPath: String = checkNotNull(handle["novelPath"])
    private val chapterPath: String = checkNotNull(handle["chapterPath"])

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    val novelKey: String get() = "$pluginId|$novelPath"
    private fun localReadingAvailable(): Boolean = !isLocal ||
        (!dev.sakura.app.data.LocalBookDeletion.blocked(novelKey) &&
            library.state.value.items.any { it.pluginId == pluginId && it.path == novelPath } &&
            cache.catalog.books.value[novelKey]?.chapters?.any { it.path == chapterPath } != false)

    fun recordReadingTime(millis: Long) {
        if (localReadingAvailable()) readingStats.add(novelKey, _state.value.novelTitle, millis)
    }
    private var readMarked = false
    private val chapterKey = BookmarkRepository.key(pluginId, novelPath, chapterPath)

    private val _toasts = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Короткие сообщения экрану: ошибки скачивания и перевода. */
    val toasts: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.merge(downloads.errors, _toasts)

    private var translateJob: Job? = null
    private var loadJob: Job? = null

    // Перевод главы: оригинальные абзацы, их места среди блоков и переведённое на данный момент (null = ещё не переведено).
    private var origBlocks: List<Block> = emptyList()
    private var tPositions: List<Int> = emptyList()
    private var tTexts: List<String> = emptyList()
    private var tResults: Array<String?> = emptyArray()
    private var previousTranslation: List<Block>? = null
    private var resultFingerprint: String? = null
    private var lastHtml: String? = null
    private var lastSite: String = ""
    private var lastHeaders: Map<String, String> = emptyMap()

    init {
        load()
        viewModelScope.launch { bookmarks.state.collect { all -> _state.update { it.copy(bookmarked = chapterKey in all) } } }
        viewModelScope.launch { downloads.state.collect { all -> _state.update { it.copy(downloaded = chapterKey in all) } } }
        viewModelScope.launch { downloads.busy.collect { all -> _state.update { it.copy(downloading = chapterKey in all) } } }
    }

    private fun segmentDone(index: Int) = tResults[index]?.let { it.isNotBlank() || tTexts[index].isBlank() } == true
    private fun doneCount() = tResults.indices.count(::segmentDone)

    /** Пересобирает показываемую главу из того, что уже переведено. */
    private fun publish(translating: String? = _state.value.translating): Int {
        val done = doneCount()
        val any = done > 0
        val draft = if (any) TranslationBlocks.apply(origBlocks, tPositions, tResults.asList()) else null
        val translated = if (done == tTexts.size && draft != null) draft else previousTranslation ?: draft
        _state.update {
            it.copy(
                translated = translated,
                showTranslation = if (translated != null || translating != null) it.showTranslation else false,
                translationDone = done,
                translationTotal = tTexts.size,
                translating = translating,
            )
        }
        return done
    }

    /**
     * Запускает перевод главы. Если часть абзацев уже переведена (например, после «Стоп» или ошибки или из сохранённого перевода),
     * переводятся только недостающие. Если переведено всё, глава переводится заново целиком.
     */
    fun startTranslation() {
        if (translateJob?.isActive == true || tTexts.isEmpty()) return
        val redo = tResults.isNotEmpty() && doneCount() == tTexts.size
        translationPhase(dev.sakura.app.data.TranslationPhase.WAITING)
        translateJob = viewModelScope.launch {
            try {
                val base = translationPrefs.translationSettingsFor("$pluginId|$novelPath")
                if (!base.prov.isSelected) throw TranslationFailure("No provider", uiText(R.string.translation_select_provider))
                translator.withChapter(chapterKey) {
                    translationPhase(dev.sakura.app.data.TranslationPhase.PREPARING)
                    val settings = translationCache.withChapterContext(base, pluginId, novelPath, chapterPath, _state.value.chapters)
                    val fingerprint = settings.fingerprint()
                    if (redo) previousTranslation = _state.value.translated
                    if (!dev.sakura.app.data.resumeFingerprintMatches(resultFingerprint, fingerprint) || redo) tResults = arrayOfNulls(tTexts.size)
                    if (!redo && settings.cache) {
                        val saved = translationCache.get(chapterKey)
                        if (saved?.verified == true && saved.fingerprint == fingerprint && saved.items.size == tTexts.size &&
                            saved.sourceSignature == dev.sakura.app.data.translationSourceSignature(tTexts)) {
                            saved.items.forEachIndexed { index, text ->
                                if (!segmentDone(index) && dev.sakura.app.data.TranslationIntegrity.check(tTexts[index], text, settings.target).status == dev.sakura.app.data.SegmentStatus.VALID)
                                    tResults[index] = text
                            }
                        }
                    }
                    resultFingerprint = fingerprint
                    val todo = tTexts.indices.filterNot(::segmentDone)
                    if (todo.isEmpty()) {
                        publish(null)
                        translationPhase(dev.sakura.app.data.TranslationPhase.COMPLETED)
                        return@withChapter
                    }
                    _state.update { it.copy(showTranslation = true, translationError = null, translationFromCache = false, translationAttempted = true, legacyTranslation = false) }
                    notifier.translateProgress(publish(uiText(R.string.ui_012)), tTexts.size, chapter = chapterKey)
                    try {
                        translationPhase(dev.sakura.app.data.TranslationPhase.TEXT)
                        var received = 0
                        var lastCheckpoint = 0
                        val resultLock = Any()
                        translator.translate(
                            todo.map { tTexts[it] },
                            onItem = { j, t -> synchronized(resultLock) {
                                if (t.isNotBlank() || tTexts[todo[j]].isBlank()) tResults[todo[j]] = t
                                val d = ++received
                                if (d == 1 || d % 5 == 0 || d == todo.size) {
                                    notifier.translateProgress(publish(), tTexts.size, chapter = chapterKey)
                                }
                            } },
                            onStatus = { status -> _state.update { it.copy(translating = status) } },
                            settings = settings,
                            useSegmentCache = !redo,
                            onCheckpoint = {
                                if (settings.cache) {
                                    val snapshot = synchronized(resultLock) {
                                        if (received == lastCheckpoint || received == todo.size) null
                                        else tResults.toList().also { lastCheckpoint = received }
                                    }
                                    if (snapshot != null) translationCache.checkpoint(chapterKey, fingerprint, snapshot, lastHtml, tTexts, settings.target, lastSite)
                                }
                            },
                        )
                        val saved = finishTranslation(fingerprint, settings.cache, settings.target)
                        if (saved && settings.cache && settings.saveIllustrations) {
                            translationPhase(dev.sakura.app.data.TranslationPhase.IMAGES)
                            val urls = origBlocks.filterIsInstance<Block.Image>().map { it.url }
                            val failed = translationCache.saveIllustrations(chapterKey, urls, lastSite, lastHeaders, _state.value.localImages)
                            val local = downloads.imageFiles(chapterKey, urls)
                            _state.update { it.copy(localImages = it.localImages + local) }
                            if (failed > 0) _toasts.tryEmit(uiText(R.string.translation_images_incomplete, failed))
                        }
                        translationPhase(if (saved) dev.sakura.app.data.TranslationPhase.COMPLETED else dev.sakura.app.data.TranslationPhase.ERROR)
                        notifier.translateDone(saved, if (saved) null else uiText(R.string.translation_save_failed), chapterKey)
                    } catch (e: CancellationException) {
                        // «Стоп»: уже переведённое сохраняем, «Продолжить» дополнит недостающее.
                        finishTranslation(fingerprint, settings.cache, settings.target)
                        notifier.cancelTranslate(chapterKey)
                        throw e
                    } catch (e: Throwable) {
                        AppLog.e("translate", "Failed to translate chapter", e)
                        val msg = (e as? TranslationFailure)?.userMessage ?: e.message ?: e.toString()
                        finishTranslation(fingerprint, settings.cache, settings.target)
                        translationPhase(dev.sakura.app.data.TranslationPhase.ERROR)
                        if ((e as? TranslationFailure)?.incomplete == true) {
                            notifier.cancelTranslate(chapterKey)
                        } else {
                            _state.update { it.copy(translationError = msg) }
                            notifier.translateDone(false, msg, chapterKey)
                            _toasts.tryEmit(uiText(R.string.ui_172, msg))
                        }
                    }
                }
            } catch (error: CancellationException) {
                translationPhase(dev.sakura.app.data.TranslationPhase.CANCELLED)
                notifier.cancelTranslate(chapterKey)
                throw error
            } catch (error: Exception) {
                val message = (error as? TranslationFailure)?.userMessage ?: uiText(R.string.ui_017)
                _state.update { it.copy(translationError = message) }
                translationPhase(dev.sakura.app.data.TranslationPhase.ERROR)
                AppLog.e("translate", "Cannot prepare translation", error)
            }
        }
    }

    private fun translationPhase(phase: dev.sakura.app.data.TranslationPhase) {
        _state.update { it.copy(translationPhase = phase, translating = if (phase.running) uiText(phase.label) else null,
            translationError = if (phase == dev.sakura.app.data.TranslationPhase.WAITING) null else it.translationError) }
    }

    private suspend fun finishTranslation(fingerprint: String, useCache: Boolean, target: String): Boolean {
        translationPhase(dev.sakura.app.data.TranslationPhase.SAVING)
        val done = publish(uiText(R.string.operation_saving))
        if (!useCache || done == 0) return true
        return kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            try {
                translationCache.put(chapterKey, fingerprint, tResults.toList(), lastHtml, tTexts, target, lastSite)
                true
            } catch (e: Exception) {
                // The translated text remains visible even when disk or SAF storage is unavailable.
                val message = uiText(R.string.translation_save_failed)
                _state.update { it.copy(translationError = message) }
                _toasts.tryEmit(message)
                false
            }
        }
    }

    fun stopTranslation() { translateJob?.cancel() }

    fun setShowTranslation(v: Boolean) { _state.update { it.copy(showTranslation = v && it.translated != null) } }

    fun toggleBookmark() {
        if (_state.value.bookmarked) bookmarks.remove(listOf(chapterKey)) else bookmarks.add(listOf(chapterKey))
    }

    /** Скачать главу или удалить загрузку, если она уже скачана. */
    fun toggleDownload() {
        if (isLocal) return
        if (_state.value.downloaded) downloads.remove(listOf(chapterKey))
        else downloads.download(pluginId, novelPath, listOf(chapterPath))
    }

    suspend fun preload(path: String) {
        if (path == chapterPath || isLocal || !downloads.allowPreload()) return
        val key = BookmarkRepository.key(pluginId, novelPath, path)
        if (key in downloads.state.value || key in translationCache.keys.value) return
        if (synchronized(prefetchMonitor) { prefetched?.first == key }) return
        try {
            val source = repo.novelSource(pluginId)
            val html = source.parseChapter(path)
            // Limit memory usage; oversized chapters are loaded normally when opened.
            if (html.length <= 2_000_000 && html.isNotBlank()) {
                withContext(Dispatchers.Default) { ContentGuard.chapter(html, HtmlBlocks.parse(html, source.meta.site)) }
                synchronized(prefetchMonitor) { prefetched = key to html }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { AppLog.d("reader", "Next chapter preload failed") }
    }

    fun clearPreload() = synchronized(prefetchMonitor) { prefetched = null }

    private fun consumePreload(): String? = synchronized(prefetchMonitor) {
        val entry = prefetched
        if (entry == null || entry.first != chapterKey) null else entry.second.also { prefetched = null }
    }

    private companion object {
        val prefetchMonitor = Any()
        var prefetched: Pair<String, String>? = null
    }

    fun load() {
        if (loadJob?.isActive == true || translateJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                AppLog.i("reader", "Chapter opened $pluginId|$novelPath|$chapterPath")
                // Скачанная глава читается с диска: сеть не нужна.
                // Сначала то, что есть на телефоне: скачанная глава, затем текст, сохранённый вместе с переводом.
                // Сеть нужна, только если нет ни того ни другого.
                val stored = translationCache.get(chapterKey)
                val localHtml = downloads.read(chapterKey) ?: stored?.html ?: stored?.previous?.html
                val htmlInMemory = if (localHtml == null && prefs.preloadNext.value) consumePreload() else null
                val plugin = if (isLocal || (localHtml == null && htmlInMemory == null)) repo.novelSource(pluginId) else null
                val offlineCatalog = cache.catalog.get(pluginId, novelPath)
                val baseUrl = plugin?.meta?.site ?: stored?.site?.takeIf { it.isNotBlank() } ?: localHtml?.takeIf { "<!--sakura-site:" in it.take(4096) }?.let {
                    runCatching { android.util.Base64.decode(it.substringAfter("<!--sakura-site:").substringBefore("-->"), android.util.Base64.DEFAULT).toString(Charsets.UTF_8) }.getOrNull()
                } ?: offlineCatalog?.site?.takeIf { it.isNotBlank() } ?: repo.installedEntry(pluginId)?.site.orEmpty()
                    .ifBlank { chapterPath.takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty() }
                val html = localHtml ?: htmlInMemory ?: checkNotNull(plugin).parseChapter(chapterPath)
                val (blocks, needsWebView) = withContext(Dispatchers.Default) {
                    val blocks = HtmlBlocks.parse(html, baseUrl)
                    val document = if ('<' in html) Jsoup.parse(html, baseUrl) else null
                    ContentGuard.chapter(html, blocks, document)
                    blocks to (document?.let(HtmlBlocks::requiresWebView) ?: false)
                }
                lastHtml = html
                // Сохранённый перевод этой главы (полный или частичный) подставляется сразу.
                origBlocks = blocks
                tPositions = TranslationBlocks.positions(blocks)
                tTexts = TranslationBlocks.texts(blocks, tPositions)
                resultFingerprint = stored?.fingerprint
                val signature = dev.sakura.app.data.translationSourceSignature(tTexts)
                val verified = stored?.verified == true && stored.sourceSignature == signature
                val target = stored?.let(::targetFor) ?: translationPrefs.settingsFor(novelKey).target
                tResults = if (verified && stored.items.size == tPositions.size)
                    stored.items.mapIndexed { i, t -> t?.takeIf {
                        dev.sakura.app.data.TranslationIntegrity.check(tTexts[i], it, target).status == dev.sakura.app.data.SegmentStatus.VALID
                    } }.toTypedArray()
                else arrayOfNulls(tPositions.size)

                // Текст главы показываем сразу, не дожидаясь списка глав.
                val cachedPage = cache.get(pluginId, novelPath)
                val cachedNovel = cachedPage?.novel
                val offline = offlineCatalog
                val cached = cachedNovel?.chapters ?: offline?.chapters
                lastSite = baseUrl
                lastHeaders = plugin?.meta?.imageHeaders ?: cachedPage?.imageHeaders.orEmpty()
                val urls = blocks.filterIsInstance<Block.Image>().map { it.url }
                val local = downloads.imageFiles(chapterKey, urls) + urls.mapNotNull { url -> plugin?.localImage(url)?.let { url to it.absolutePath } }.toMap()
                previousTranslation = stored?.previous?.let { previous ->
                    when {
                        previous.items.any { it.isNullOrBlank() } -> null
                        previous.verified && previous.sourceSignature == signature && previous.items.size == tTexts.size ->
                            TranslationBlocks.apply(blocks, tPositions, previous.items)
                        !previous.verified && previous.items.size == tTexts.size -> legacyTranslation(blocks, previous)
                        else -> previousMarkupTranslation(blocks, previous) ?: previousLineBreakTranslation(html, baseUrl, blocks, previous)
                    }
                }
                if (previousTranslation == null && stored != null) {
                    previousTranslation = when {
                        !stored.verified && stored.items.size == tTexts.size -> legacyTranslation(blocks, stored)
                        !verified -> previousMarkupTranslation(blocks, stored) ?: previousLineBreakTranslation(html, baseUrl, blocks, stored)
                        else -> null
                    }
                }
                _state.update {
                    it.copy(novelTitle = cachedNovel?.name ?: it.novelTitle, blocks = blocks, rawHtml = html, baseUrl = baseUrl, needsWebView = needsWebView, loading = false, imageHeaders = lastHeaders, localImages = local,
                        showTranslation = doneCount() > 0 || previousTranslation != null, translationFromCache = stored != null,
                        translationAttempted = stored != null, legacyTranslation = stored?.verified == false)
                }
                publish(null)
                // Глава открыта: запоминаем для «Продолжить». Прочитанной она станет, когда дочитают до конца.
                if (localReadingAvailable()) library.markOpened(pluginId, novelPath, chapterPath, cached?.firstOrNull { it.path == chapterPath }?.name.orEmpty())
                // Opening is already successful; slow TOC loading or immediately leaving the reader must not lose history.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { recordHistory(cached.orEmpty()) }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val chapters = cached ?: plugin?.let { loadChapterList(it) }.orEmpty()
                applyChapters(chapters)
                chapters.firstOrNull { it.path == chapterPath }?.name?.let {
                    if (localReadingAvailable()) library.markOpened(pluginId, novelPath, chapterPath, it)
                }
                if (chapters.isNotEmpty() && chapters != cached) recordHistory(chapters)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("reader", "Failed to open chapter $chapterPath", e)
                _state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
            }
        }
    }

    private fun targetFor(stored: dev.sakura.app.data.StoredTranslation): String {
        val fields = stored.fingerprint.split('|', limit = 6)
        val oldTarget = if (fields.firstOrNull() == "google") fields.getOrNull(2) else fields.getOrNull(4)
        return stored.targetLanguage ?: oldTarget ?: translationPrefs.settingsFor(novelKey).target
    }

    private fun legacyTranslation(
        blocks: List<Block>, stored: StoredTranslation, positions: List<Int> = tPositions, texts: List<String> = tTexts,
    ): List<Block>? {
        if (stored.items.size != texts.size) return null
        val target = targetFor(stored)
        val legacy = stored.items.mapIndexed { i, text ->
            text?.takeIf { dev.sakura.app.data.TranslationIntegrity.check(dev.sakura.app.data.TranslationIntegrity.plain(texts[i]), it, target).status == dev.sakura.app.data.SegmentStatus.VALID }
        }
        return if (legacy.any { it != null }) TranslationBlocks.applyLegacy(blocks, positions, legacy) else null
    }

    private fun previousMarkupTranslation(blocks: List<Block>, stored: StoredTranslation): List<Block>? {
        if (!stored.verified) return null
        val html = lastHtml
        val parsed = if (html?.contains("<pre", ignoreCase = true) == true)
            HtmlBlocks.parse(html, lastSite, preserveWhitespace = false) else blocks
        val old = TranslationBlocks.withoutMarkup(parsed)
        val positions = TranslationBlocks.positions(old)
        val texts = TranslationBlocks.texts(old, positions)
        if (texts.size != stored.items.size || stored.sourceSignature != dev.sakura.app.data.translationSourceSignature(texts)) return null
        return TranslationBlocks.apply(old, positions, stored.items)
    }

    private fun previousLineBreakTranslation(
        html: String, site: String, blocks: List<Block>, stored: StoredTranslation,
    ): List<Block>? {
        if (!html.contains("<br", ignoreCase = true)) return null
        val old = HtmlBlocks.parse(html, site, splitLineBreaks = true)
        val positions = TranslationBlocks.positions(old)
        if (stored.items.size != positions.size) return null
        val texts = TranslationBlocks.texts(old, positions)
        val translated = if (stored.verified) {
            if (stored.sourceSignature != dev.sakura.app.data.translationSourceSignature(texts)) return null
            TranslationBlocks.apply(old, positions, stored.items)
        } else legacyTranslation(old, stored, positions, texts) ?: return null
        var index = 0
        val merged = blocks.map { block ->
            if (block is Block.Paragraph) {
                val parts = block.text.text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
                val builder = androidx.compose.ui.text.AnnotatedString.Builder()
                for (line in parts) {
                    val before = old.getOrNull(index) as? Block.Paragraph ?: return null
                    val after = translated[index++] as Block.Paragraph
                    if (before.text.text != line) return null
                    if (builder.length > 0) builder.append("\n")
                    builder.append(after.text)
                }
                Block.Paragraph(builder.toAnnotatedString())
            } else {
                if (old.getOrNull(index) != block) return null
                translated[index++]
            }
        }
        return merged.takeIf { index == old.size }
    }

    /** Экран долистали до конца главы: отмечаем её прочитанной (один раз за открытие). */
    fun markRead() {
        if (readMarked || !localReadingAvailable()) return
        readMarked = true
        AppLog.i("reader", "Chapter finished: $chapterPath")
        library.markRead(pluginId, novelPath, chapterPath, _state.value.title)
        readingStats.markCompleted(novelKey, _state.value.novelTitle, chapterPath)
    }

    fun restorePosition(): ReadPosition? = positions.get(pluginId, novelPath, chapterPath).also {
        AppLog.d("reader", "Reading position: " + (it?.let { p -> "block ${p.index}, offset ${p.offset}" } ?: "none"))
    }

    fun savePosition(index: Int, offset: Int, atEnd: Boolean) {
        if (localReadingAvailable()) positions.save(pluginId, novelPath, chapterPath, index, offset, atEnd)
    }

    fun restoreWebProgress(): Float {
        val saved = positions.get(pluginId, novelPath, "$chapterPath|web-render")
        if (saved != null) return (saved.offset / 100000f).coerceIn(0f, 1f)
        val native = positions.get(pluginId, novelPath, chapterPath)
        return ((native?.index ?: 0).toFloat() / _state.value.blocks.size.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    fun saveWebProgress(progress: Float, atEnd: Boolean) {
        if (localReadingAvailable()) positions.save(
            pluginId, novelPath, "$chapterPath|web-render", 0,
            (progress.coerceIn(0f, 1f) * 100000).toInt(), atEnd,
        )
    }

    /** Адрес страницы главы на сайте (для режима WebView). */
    fun openWeb(onUrl: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { repo.novelSource(pluginId).resolveUrl(chapterPath, false) }.onSuccess(onUrl)
        }
    }

    /**
     * Кэша романа нет: процесс могли убить (экран читалки восстановился сам), главы ещё догружаются на экране романа
     * или их догрузка не удалась. Без списка не было бы ни заголовка, ни перехода к соседним главам. Ошибка тут не фатальна:
     * глава уже показана, просто без соседей.
     */
    /** Соседние главы, список глав и счётчики считаем внутри перевода текущей главы (если плагин отдаёт переводчиков). */
    private fun branchOf(all: List<ChapterItem>): List<ChapterItem> {
        val current = all.firstOrNull { it.path == chapterPath } ?: return all
        return all.filter { it.scanlator.orEmpty() == current.scanlator.orEmpty() }
    }

    private suspend fun loadChapterList(plugin: NovelSource): List<ChapterItem> = try {
        cache.withRefresh(pluginId, novelPath) {
            cache.get(pluginId, novelPath)?.let { return@withRefresh it.novel.chapters }
            cache.catalog.get(pluginId, novelPath)?.let { return@withRefresh it.chapters }
            val complete = plugin.loadChapterPages(novelPath, onIdentified = { cache.identify(pluginId, novelPath, it) })
            cache.put(pluginId, novelPath, complete, plugin.meta.imageHeaders)
            complete.chapters
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        emptyList()
    }

    /** Глава открыта: роман попадает в историю (даже если его нет в библиотеке). */
    private suspend fun recordHistory(all: List<ChapterItem>) {
        if (!localReadingAvailable()) return
        val chapters = branchOf(all)
        val cachedNovel = cache.get(pluginId, novelPath)
        val libItem = library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == novelPath }
        history.record(
            HistoryItem(
                pluginId = pluginId,
                path = novelPath,
                name = cachedNovel?.novel?.name ?: cache.catalog.get(pluginId, novelPath)?.name ?: libItem?.name ?: novelPath,
                cover = cachedNovel?.novel?.cover ?: libItem?.cover,
                imageHeaders = cachedNovel?.imageHeaders ?: libItem?.imageHeaders.orEmpty(),
                chapterCount = chapters.size.takeIf { it > 0 } ?: cachedNovel?.novel?.chapters?.size ?: libItem?.chapterCount ?: 0,
                chapterPath = chapterPath,
                chapterName = chapters.firstOrNull { it.path == chapterPath }?.name.orEmpty(),
                time = System.currentTimeMillis(),
            )
        )
    }

    private suspend fun applyChapters(all: List<ChapterItem>) {
        val chapters = branchOf(all)
        val idx = chapters.indexOfFirst { it.path == chapterPath }
        // Обычно главы идут от старых к новым; если наоборот (по номерам) — меняем направление.
        val first = chapters.firstOrNull()?.chapterNumber
        val last = chapters.lastOrNull()?.chapterNumber
        val ascending = first == null || last == null || first <= last
        val prev = if (idx < 0) null else chapters.getOrNull(if (ascending) idx - 1 else idx + 1)
        val next = if (idx < 0) null else chapters.getOrNull(if (ascending) idx + 1 else idx - 1)
        val novelTitle = cache.get(pluginId, novelPath)?.novel?.name
            ?: cache.catalog.get(pluginId, novelPath)?.name
            ?: library.state.value.items.firstOrNull { it.pluginId == pluginId && it.path == novelPath }?.name
            ?: ""
        _state.update {
            it.copy(
                title = chapters.getOrNull(idx)?.name.orEmpty(),
                novelTitle = novelTitle,
                prevPath = prev?.path,
                nextPath = next?.path,
                chapters = chapters,
                chapterNumber = if (idx < 0) 0 else if (ascending) idx + 1 else chapters.size - idx,
                chapterTotal = chapters.size,
                chapterPath = chapterPath,
            )
        }
    }
}
