package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import dev.sakura.app.ui.reader.HtmlBlocks
import dev.sakura.app.ui.reader.Block
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Перевод нескольких глав подряд (кнопка перевода в панели выделения списка глав). Каждая глава берётся с диска, если скачана,
 * иначе из кэша перевода или с сайта; оригинал не добавляется в загрузки.
 */
class TranslationQueue(
    private val repo: PluginRepository,
    private val downloads: ChapterDownloads,
    private val translator: ChapterTranslator,
    private val cache: TranslationCache,
    private val prefs: TranslationPrefs,
    private val notifier: Notifier,
    private val novelCache: NovelCache,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val registration = Any()

    data class Progress(val done: Int = 0, val total: Int = 0)
    private val _progress = MutableStateFlow(Progress())
    val progress = _progress.asStateFlow()
    private val cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeChapter: kotlinx.coroutines.Job? = null
    fun cancelAll() { cancelled.addAll(_busy.value); activeChapter?.cancel() }
    private val _busy = MutableStateFlow(emptySet<String>())
    /** Ключи глав, которые ждут перевода или переводятся сейчас. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _operations = MutableStateFlow<Map<String, TranslationOperation>>(emptyMap())
    val operations = _operations.asStateFlow()
    private fun phase(key: String, phase: TranslationPhase, done: Int = 0, total: Int = 0) {
        _operations.update { previous ->
            val next = TranslationOperation(phase, done, total)
            if (previous[key]?.description() == next.description()) previous
            else {
                val updated = previous + (key to next)
                updated.filterValues { it.phase.running } + updated.filterValues { !it.phase.running }.entries.toList().takeLast(300).associate { it.toPair() }
            }
        }
    }

    private val _failures = MutableStateFlow(emptyList<DownloadFailure>())
    /** Главы, которые не удалось перевести, с причиной. */
    val failures: StateFlow<List<DownloadFailure>> = _failures.asStateFlow()

    fun clearFailures() { _failures.value = emptyList() }
    internal fun forgetNovel(key: String) { _failures.update { it.filterNot { f -> f.key.startsWith("$key|") } } }

    /** Ставит в очередь заново все главы из списка ошибок. */
    fun retryFailed() {
        val list = _failures.value
        _failures.value = emptyList()
        list.groupBy { f -> f.key.split('|', limit = 3).take(2).joinToString("|") }.forEach { (novelKey, fs) ->
            val parts = novelKey.split('|', limit = 2)
            translate(parts[0], parts.getOrElse(1) { "" }, fs.map { it.key.split('|', limit = 3).getOrElse(2) { "" } })
        }
    }

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun translate(pluginId: String, novelPath: String, chapterPaths: Collection<String>) {
        val items = synchronized(registration) {
            if (LocalBookDeletion.blocked("$pluginId|$novelPath")) return
            val queued = _busy.value
            val accepted = chapterPaths.distinct().map { it to BookmarkRepository.key(pluginId, novelPath, it) }
                .filter { (_, key) -> key !in queued }
            if (accepted.isEmpty()) return
            _busy.update { it + accepted.map { (_, key) -> key } }
            _progress.update { (if (it.done >= it.total) Progress() else it).let { p -> p.copy(total = p.total + accepted.size) } }
            accepted
        }
        items.forEach { phase(it.second, TranslationPhase.WAITING) }
        scope.launch {
            lock.withLock {
                var done = 0
                var skipped = 0
                var failed = 0
                var cancelledCount = 0
                var imageFailures = 0
                var lastError = ""
                try {
                    notifier.translateProgress(0, items.size, uiText(R.string.ui_004), uiText(R.string.ui_034))
                    items.forEachIndexed { index, (path, key) ->
                        try {
                            if (key in cancelled) throw CancellationException("Translation cancelled")
                            val result = kotlinx.coroutines.supervisorScope {
                                val operation = async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                                    translateChapter(pluginId, novelPath, path, key)
                                }
                                activeChapter = operation
                                try {
                                    if (key in cancelled) operation.cancel()
                                    operation.await()
                                } finally { activeChapter = null }
                            }
                            imageFailures += result.imageFailures
                            if (result.skipped) skipped++ else done++
                            phase(key, TranslationPhase.COMPLETED)
                            _failures.update { list -> list.filterNot { it.key == key } }
                        } catch (error: CancellationException) {
                            phase(key, TranslationPhase.CANCELLED)
                            cancelledCount++
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (key !in cancelled) throw error
                        } catch (error: Exception) {
                            phase(key, TranslationPhase.ERROR)
                            failed++
                            lastError = (error as? TranslationFailure)?.userMessage ?: uiText(R.string.ui_017)
                            _failures.update { list -> list.filterNot { it.key == key } + DownloadFailure(key, lastError) }
                            AppLog.e("translate", "Failed to translate chapter", error)
                        } finally {
                            _busy.update { it - key }
                            cancelled.remove(key)
                            _progress.update { it.copy(done = it.done + 1) }
                        }
                        notifier.translateProgress(index + 1, items.size, uiText(R.string.ui_004), uiText(R.string.ui_034))
                    }
                    val summary = buildString {
                        append(uiText(R.string.ui_035, done))
                        if (cancelledCount > 0) append("\n" + uiText(R.string.operation_cancelled) + ": " + cancelledCount)
                        if (skipped > 0) append(uiText(R.string.ui_036, skipped))
                        if (failed > 0) append(uiText(R.string.ui_037, failed, lastError))
                        if (imageFailures > 0) append("\n" + uiText(R.string.translation_images_incomplete, imageFailures))
                    }
                    if (cancelledCount > 0) notifier.cancelTranslateQueue()
                    else notifier.translateDone(failed == 0, summary)
                    _messages.tryEmit(summary)
                } finally {
                    val remaining = items.map { it.second }.filter { it in _busy.value }
                    remaining.forEach { phase(it, TranslationPhase.CANCELLED) }
                    _busy.update { it - remaining.toSet() }
                    cancelled.removeAll(remaining.toSet())
                    _progress.update { it.copy(done = it.done + remaining.size) }
                }
            }
        }
    }

    private data class ChapterResult(val skipped: Boolean, val imageFailures: Int = 0)

    private suspend fun translateChapter(pluginId: String, novelPath: String, path: String, key: String): ChapterResult =
        translator.withChapter(key) {
            phase(key, TranslationPhase.PREPARING)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val base = prefs.translationSettingsFor(libraryKey(pluginId, novelPath))
            if (!base.prov.isSelected) throw TranslationFailure("No provider", uiText(R.string.translation_select_provider))
            val settings = if (base.contextEnabled) cache.withChapterContext(base, pluginId, novelPath, path,
                novelCache.get(pluginId, novelPath)?.novel?.chapters.orEmpty()) else base
            val fingerprint = settings.fingerprint()
            val stored = cache.get(key)
            val plugin = repo.novelSource(pluginId)
            val html = downloads.read(key) ?: stored?.html ?: plugin.parseChapter(path)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val blocks = HtmlBlocks.parse(html, plugin.meta.site)
            ContentGuard.chapter(html, blocks)
            val texts = TranslationBlocks.texts(blocks, TranslationBlocks.positions(blocks))
            if (texts.isEmpty()) return@withChapter ChapterResult(true)
            val out = arrayOfNulls<String>(texts.size)
            if (settings.cache && stored?.verified == true && resumeFingerprintMatches(stored.fingerprint, fingerprint) &&
                stored.sourceSignature == translationSourceSignature(texts) && stored.items.size == texts.size) {
                stored.items.forEachIndexed { index, text ->
                    out[index] = text?.takeIf { TranslationIntegrity.check(texts[index], it, settings.target).status == SegmentStatus.VALID }
                }
            }
            val todo = texts.indices.filter { out[it] == null || (out[it].isNullOrBlank() && texts[it].isNotBlank()) }
            if (todo.isNotEmpty()) {
                val resultLock = Any()
                var received = 0
                var lastCheckpoint = 0
                try {
                    phase(key, TranslationPhase.TEXT, texts.size - todo.size, texts.size)
                    translator.translate(todo.map { texts[it] }, settings = settings, onItem = { index, text ->
                        synchronized(resultLock) {
                            if (text.isNotBlank() || texts[todo[index]].isBlank()) out[todo[index]] = text
                            received++
                            phase(key, TranslationPhase.TEXT, texts.size - todo.size + received, texts.size)
                        }
                    }, onStatus = {}, onCheckpoint = {
                        if (settings.cache) {
                            val snapshot = synchronized(resultLock) {
                                if (received == lastCheckpoint || received == todo.size) null
                                else out.toList().also { lastCheckpoint = received }
                            }
                            if (snapshot != null) cache.checkpoint(key, fingerprint, snapshot, html, texts, settings.target, plugin.meta.site)
                        }
                    })
                } finally {
                    if (settings.cache && out.any { it != null }) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        phase(key, TranslationPhase.SAVING)
                        cache.put(key, fingerprint, out.toList(), html, texts, settings.target, plugin.meta.site)
                    }
                }
            }
            var imageFailures = 0
            if (settings.cache && settings.saveIllustrations && out.all { !it.isNullOrBlank() }) {
                phase(key, TranslationPhase.IMAGES)
                imageFailures = cache.saveIllustrations(key, blocks.filterIsInstance<Block.Image>().map { it.url }, plugin.meta.site, plugin.meta.imageHeaders)
            }
            ChapterResult(todo.isEmpty(), imageFailures)
        }
}
