package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONObject
import dev.sakura.app.ui.reader.Block
import dev.sakura.app.ui.reader.HtmlBlocks
import dev.sakura.plugin.AppLog
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import dev.sakura.app.data.tadami.useResponse
import kotlinx.coroutines.currentCoroutineContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Plain HTML and shared images are stored per novel, independently of translations.
 * Chapter keys retain the same identity as bookmarks.
 * Скачивание идёт по одной главе за раз, чтобы не нагружать сайт.
 */
/** Глава, которую не удалось скачать, и причина. */
data class DownloadFailure(val key: String, val message: String)

class ChapterDownloads(context: Context, private val repo: PluginRepository, private val client: OkHttpClient, private val layout: NovelDownloadStorage, private val operations: OperationHistory) {
    private val appContext = context.applicationContext
    private val imageClient by lazy { SourceImages.configure(client.newBuilder()).build() }
    private val prefs = appContext.getSharedPreferences("sakura_download_storage", Context.MODE_PRIVATE)
    val network = dev.sakura.plugin.SourceNetwork(appContext).prefs
    val folder = layout.folder
    val folderName: String get() = layout.folderName
    private val _wifiOnly = MutableStateFlow(prefs.getBoolean("wifiOnly", false))
    val wifiOnly = _wifiOnly.asStateFlow()
    fun setWifiOnly(value: Boolean) = setMobileMode(if (value) "wifi" else "always")
    private val _waitingForWifi = MutableStateFlow(emptySet<String>())
    val waitingForWifi = _waitingForWifi.asStateFlow()

    val mobileMode get() = network.getString("downloads", null) ?: if (_wifiOnly.value) "wifi" else if (prefs.contains("wifiOnly")) "always" else "ask"
    fun setMobileMode(mode: String) {
        network.edit().putString("downloads", mode).apply()
        _wifiOnly.value = mode == "wifi"
        prefs.edit().putBoolean("wifiOnly", _wifiOnly.value).apply()
    }
    private val connectivity get() = appContext.getSystemService(android.net.ConnectivityManager::class.java)
    private fun metered() = connectivity?.let { it.activeNetwork != null && it.isActiveNetworkMetered } == true
    fun unmetered(): Boolean = connectivity?.let { it.activeNetwork != null && !it.isActiveNetworkMetered } == true
    fun allowUpdate(): Boolean {
        val updates = appContext.getSharedPreferences("sakura_library_updates", Context.MODE_PRIVATE)
        val restricted = updates.getBoolean("unmetered", network.getBoolean("updateUnmetered", false))
        return !restricted || unmetered()
    }
    fun allowPreload() = !network.getBoolean("preloadUnmetered", false) || unmetered()

    private val approvalLock = Mutex()
    private val _approval = MutableStateFlow<kotlinx.coroutines.CompletableDeferred<Boolean>?>(null)
    val approval = _approval.asStateFlow()
    private suspend fun confirmMobile(key: String): Boolean = approvalLock.withLock {
        if (key in cancelled || !metered() || mobileMode != "ask") return@withLock false
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        _approval.value = answer
        try {
            while (!answer.isCompleted && key !in cancelled && metered() && mobileMode == "ask") delay(250)
            answer.isCompleted && answer.await()
        } finally { _approval.value = null }
    }

    /** Extra illustration downloads must respect the same network policy as chapter downloads.
     * Do not block a completed translation while waiting for Wi-Fi. */
    internal suspend fun allowTranslationImageNetwork(key: String): Boolean {
        if (_maintenance.value) return false
        if (!network.getBoolean("skipConnection", false) && connectivity?.activeNetwork == null) return false
        if (mobileMode == "wifi") return wifiAvailable()
        if (mobileMode == "ask" && metered()) {
            val approved = confirmMobile(key)
            return approved || !metered() || mobileMode == "always" || (mobileMode == "wifi" && wifiAvailable())
        }
        return true
    }

    private fun wifiAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        val capabilities = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }

    private suspend fun waitForWifi(pluginId: String, key: String) {
        try {
            while (pluginId != dev.sakura.plugin.LocalNovelSource.ID && _wifiOnly.value && !wifiAvailable() && key !in cancelled) {
                _waitingForWifi.update { it + key }
                delay(1000)
            }
        } finally {
            _waitingForWifi.update { it - key }
        }
    }

    private val _includeImages = MutableStateFlow(prefs.getBoolean("images", true))
    val includeImages: StateFlow<Boolean> = _includeImages.asStateFlow()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()
    private val _maintenance = MutableStateFlow(false)
    val maintenance: StateFlow<Boolean> = _maintenance.asStateFlow()
    fun setIncludeImages(value: Boolean) {
        prefs.edit().putBoolean("images", value).apply()
        _includeImages.value = value
    }
    private val indexFile = File(context.filesDir, "downloads_v2.json")
    private val atomicIndex = AtomicFile(indexFile)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetchLock = Mutex()
    private val queueLock = Any()

    // Onboarding and the global approval prompt only need preferences, not the chapter index.
    private val _state by lazy { MutableStateFlow(load()) }
    private val indexRecovery by lazy {
        scope.launch {
            fetchLock.withLock {
                try {
                    layout.recoverRegistries()
                    reconcileIndex()
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) { AppLog.w("download", "Cannot reconcile downloaded chapters", error) }
            }
        }
    }
    /** Ключи скачанных глав. */
    val state: StateFlow<Set<String>> by lazy {
        val flow = _state.asStateFlow()
        indexRecovery
        flow
    }

    private val _busy = MutableStateFlow(emptySet<String>())
    /** Ключи глав, которые сейчас скачиваются или стоят в очереди. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _progress = MutableStateFlow(DownloadProgress())
    /** Общий прогресс текущей очереди (для уведомления). После завершения очереди следующая начинается с нуля. */
    val progress: StateFlow<DownloadProgress> = _progress.asStateFlow()

    private val _failures = MutableStateFlow(emptyList<DownloadFailure>())
    /** Главы, которые не удалось скачать, с причиной. Живёт, пока приложение запущено, или пока вы не очистите список. */
    val failures: StateFlow<List<DownloadFailure>> = _failures.asStateFlow()

    /** Ставит в очередь заново все главы из списка ошибок. */
    fun retryFailed() {
        val list = _failures.value
        _failures.value = emptyList()
        list.groupBy { f -> f.key.split('|', limit = 3).take(2).joinToString("|") }.forEach { (novelKey, fs) ->
            val parts = novelKey.split('|', limit = 2)
            download(parts[0], parts.getOrElse(1) { "" }, fs.map { it.key.split('|', limit = 3).getOrElse(2) { "" } })
        }
    }

    fun clearFailures() { _failures.value = emptyList() }
    // Stop queued work at the next chapter boundary. A currently writing chapter is allowed to commit.
    private val cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val downloadJobs = java.util.concurrent.ConcurrentHashMap<kotlinx.coroutines.Job, Set<String>>()
    private val downloadRegistrations = mutableMapOf<String, Any>()
    fun cancelAll() { cancelled.addAll(_busy.value) }
    internal fun stopForSystemTimeout() {
        cancelled.addAll(_busy.value)
        downloadJobs.keys.forEach { it.cancel() }
        _errors.tryEmit(uiText(R.string.download_system_timeout))
    }

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Сообщения об ошибках скачивания (для снекбара). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    /** Ставит главы в очередь; уже скачанные и уже качающиеся пропускает. */
    fun download(pluginId: String, novelPath: String, chapterPaths: Collection<String>) {
        val registration = Any()
        val keys = synchronized(queueLock) {
            if (_maintenance.value || LocalBookDeletion.blocked("$pluginId|$novelPath")) return
            val queued = _busy.value
            val downloaded = _state.value
            val accepted = chapterPaths.distinct().map { it to BookmarkRepository.key(pluginId, novelPath, it) }
                .filter { (_, k) -> k !in downloaded && k !in queued }
            if (accepted.isEmpty()) return
            accepted.forEach { downloadRegistrations[it.second] = registration }
            _busy.update { it + accepted.map { (_, k) -> k } }
            _progress.update { cur ->
                val progress = if (cur.finished) DownloadProgress() else cur
                progress.copy(total = progress.total + accepted.size)
            }
            accepted
        }
        // Служба держит процесс живым и показывает уведомление. Если система её запуск не разрешила, качаем и без неё.
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(appContext, android.content.Intent(appContext, dev.sakura.app.DownloadService::class.java))
        }
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var mobileApproved = false
            var failed = 0
            var failedImages = 0
            var lastError = ""
            for ((path, key) in keys) {
                try {
                    var completed: Boolean? = null
                    while (completed == null) {
                        waitForWifi(pluginId, key)
                        if (pluginId != dev.sakura.plugin.LocalNovelSource.ID && key !in cancelled && mobileMode == "ask" && !mobileApproved && metered()) {
                            mobileApproved = confirmMobile(key)
                            if (!mobileApproved && mobileMode == "ask" && metered()) cancelled.addAll(keys.map { it.second }.filter { it in _busy.value })
                        }
                        completed = fetchLock.withLock {
                        if (pluginId != dev.sakura.plugin.LocalNovelSource.ID && key !in cancelled && mobileMode == "ask" && !mobileApproved && metered()) return@withLock null
                        if (pluginId != dev.sakura.plugin.LocalNovelSource.ID && _wifiOnly.value && !wifiAvailable() && key !in cancelled) return@withLock null
                        if (cancelled.remove(key) || LocalBookDeletion.blocked("$pluginId|$novelPath") ||
                            (pluginId == dev.sakura.plugin.LocalNovelSource.ID && !File(dev.sakura.plugin.LocalNovelSource.root(appContext), novelPath).isDirectory)) return@withLock false
                        if (key in _state.value) return@withLock true
                        if (pluginId != dev.sakura.plugin.LocalNovelSource.ID && !network.getBoolean("skipConnection", false) && connectivity?.activeNetwork == null)
                            throw IOException(uiText(R.string.network_offline))
                        layout.ensureChapterName(key)
                        val plugin = repo.novelSource(pluginId)
                        val html = plugin.parseChapter(path)
                        failedImages += saveChapter(key, html, plugin.meta.site, plugin.meta.imageHeaders, plugin::localImage)
                        commitIndex(_state.value + key)
                        true
                        }
                    }
                    if (completed != true) { _progress.update { it.copy(total = (it.total - 1).coerceAtLeast(0)) }; continue }
                    _failures.update { list -> list.filter { it.key != key } }
                    _progress.update { it.copy(done = it.done + 1) }
                    operations.record(key, false)
                    AppLog.i("download", "Chapter downloaded $key")
                } catch (e: CancellationException) {
                    _progress.update { it.copy(total = (it.total - 1).coerceAtLeast(it.done + it.failed)) }
                    throw e
                } catch (e: Throwable) {
                    failed++
                    _progress.update { it.copy(failed = it.failed + 1) }
                    lastError = e.message ?: e.toString()
                    _failures.update { list -> list.filter { it.key != key } + DownloadFailure(key, lastError) }
                    AppLog.e("download", "Failed to download chapter $key", e)
                } finally {
                    synchronized(queueLock) {
                        if (downloadRegistrations[key] === registration) {
                            downloadRegistrations.remove(key)
                            _busy.update { it - key }
                            cancelled.remove(key)
                        }
                    }
                }
                delay(300)
            }
            if (failed > 0) _errors.tryEmit(uiText(R.string.ui_023, failed, lastError))
            else if (failedImages > 0) _errors.tryEmit(uiText(R.string.ui_024, failedImages))
        }
        val registered = keys.mapTo(HashSet()) { it.second }
        downloadJobs[job] = registered
        job.invokeOnCompletion {
            downloadJobs.remove(job)
            synchronized(queueLock) {
                val remaining = registered.filterTo(HashSet()) { downloadRegistrations[it] === registration && it in _busy.value }
                remaining.forEach { downloadRegistrations.remove(it) }
                _busy.update { it - remaining }
                cancelled.removeAll(remaining)
                _progress.update { it.copy(total = (it.total - remaining.size).coerceAtLeast(it.done + it.failed)) }
            }
        }
        job.start()
    }

    /**
     * Сохраняет уже полученный текст главы как скачанный (без повторного запроса к сайту): так переведённая глава
     * остаётся на телефоне. Иллюстрации докачиваются.
     */
    fun store(pluginId: String, novelPath: String, chapterPath: String, html: String, site: String, headers: Map<String, String>) {
        val key = BookmarkRepository.key(pluginId, novelPath, chapterPath)
        if (key in _state.value || key in _busy.value || _maintenance.value) return
        scope.launch {
            try {
                if (pluginId != dev.sakura.plugin.LocalNovelSource.ID && _includeImages.value &&
                    mobileMode == "ask" && metered() && !confirmMobile(key) && metered() && mobileMode == "ask") return@launch
                fetchLock.withLock {
                    if (!_maintenance.value && key !in _state.value && !LocalBookDeletion.blocked("$pluginId|$novelPath") &&
                        (pluginId != dev.sakura.plugin.LocalNovelSource.ID || File(dev.sakura.plugin.LocalNovelSource.root(appContext), novelPath).isDirectory)) {
                        layout.ensureChapterName(key)
                        if (_wifiOnly.value && !wifiAvailable() && _includeImages.value && pluginId != dev.sakura.plugin.LocalNovelSource.ID) throw IOException("Wi-Fi required for image download")
                        saveChapter(key, html, site, headers)
                        commitIndex(_state.value + key)
                        operations.record(key, false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.e("download", "Failed to save chapter $key", e)
            }
        }
    }

    private fun chapterName(key: String) = layout.path(key) + "/" + layout.chapterStem(key) + ".html"
    private fun manifestName(key: String) = layout.path(key) + "/" + sha1(key) + ".images.json"
    internal fun translationManifestName(key: String) = layout.path(key) + "/_translated/" + sha1(key) + ".images.json"
    private val imageLeaf = Regex("img-[a-f0-9]{64}\\.bin")

    private fun readImageMap(st: DownloadStorage, name: String, novelPath: String): Map<String, String> {
        val json = JSONObject(st.input(name).bufferedReader().use { it.readText() })
        return json.keys().asSequence().associateWith { json.getString(it) }.also { map ->
            require(map.values.all { it.substringBeforeLast('/') == "$novelPath/_images" && imageLeaf.matches(it.substringAfterLast('/')) })
        }
    }

    private fun translationManifest(st: DownloadStorage, key: String): Map<String, String> {
        val name = translationManifestName(key)
        return if (st.exists(name)) readImageMap(st, name, layout.path(key)) else emptyMap()
    }

    data class DeletionSpace(val originals: Long, val translations: Long, val shared: Long, val originalCount: Int, val translationCount: Int)

    internal suspend fun availableCounts(originals: Collection<String>, translations: Collection<String>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        layout.inspect { st ->
            originals.count { st.exists(chapterName(it)) } to
                translations.count { st.exists(layout.path(it) + "/_translated/" + layout.chapterStem(it) + ".chapter.json") }
        }
    }

    internal suspend fun deletionSpace(originalKeys: Set<String>, translatedKeys: Set<String>): DeletionSpace = withContext(Dispatchers.IO) {
        layout.access { st ->
            val inventory = st.inventory()
            val originals = originalKeys.filter { chapterName(it) in inventory }
            val translations = translatedKeys.filter { layout.path(it) + "/_translated/" + layout.chapterStem(it) + ".chapter.json" in inventory }
            val originalManifests = originals.mapTo(HashSet(), ::manifestName)
            val translatedManifests = translations.mapTo(HashSet(), ::translationManifestName)
            val originalImages = hashSetOf<String>()
            val translatedImages = hashSetOf<String>()
            val retained = hashSetOf<String>()
            val registered = layout.registeredPaths()
            for (name in inventory.keys.filter { it.endsWith(".images.json") }) {
                val parent = name.substringBeforeLast('/')
                val novel = if (parent.substringAfterLast('/') == "_translated") parent.substringBeforeLast('/') else parent
                if (novel !in registered) continue
                val images = readImageMap(st, name, novel).values
                when (name) {
                    in originalManifests -> originalImages.addAll(images)
                    in translatedManifests -> translatedImages.addAll(images)
                    else -> retained.addAll(images)
                }
            }
            fun bytes(files: Collection<String>) = files.sumOf { inventory[it] ?: 0L }
            DeletionSpace(
                bytes(originals.map(::chapterName) + originalManifests) + bytes(originalImages - translatedImages - retained),
                bytes(translations.map { layout.path(it) + "/_translated/" + layout.chapterStem(it) + ".chapter.json" } + translatedManifests) + bytes(translatedImages - originalImages - retained),
                bytes(originalImages.intersect(translatedImages) - retained), originals.size, translations.size,
            )
        }
    }

    private fun saveTranslationManifest(st: DownloadStorage, key: String, images: Map<String, String>) {
        val name = translationManifestName(key)
        val bytes = JSONObject(images).toString().toByteArray(Charsets.UTF_8)
        st.replace(name) { it.write(bytes) }
        layout.noteSize(name, bytes.size.toLong())
    }

    private fun blobName(key: String, digest: String) = layout.path(key) + "/_images/img-" + digest + ".bin"

    private fun manifest(st: DownloadStorage, key: String): Map<String, String> {
        val first = st.input(chapterName(key)).bufferedReader().use { it.readLine().orEmpty() }
        val encoded = first.takeIf { it.startsWith("<!--sakura-images:") && it.endsWith("-->") }
            ?.removePrefix("<!--sakura-images:")?.removeSuffix("-->")
        val json = when {
            encoded != null -> JSONObject(String(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP), Charsets.UTF_8))
            st.exists(manifestName(key)) -> JSONObject(st.input(manifestName(key)).bufferedReader().use { it.readText() })
            else -> return emptyMap()
        }
        return json.keys().asSequence().associateWith { json.getString(it) }.also { entries ->
            require(entries.values.all { it.startsWith(layout.path(key) + "/_images/") && it.substringAfterLast('/').matches(Regex("img-[a-f0-9]{64}\\.bin")) && it == blobName(key, it.substringAfterLast('/').removePrefix("img-").removeSuffix(".bin")) })
        }
    }

    private fun putBlob(st: DownloadStorage, key: String, file: File): String {
        val digest = file.inputStream().sha256()
        val name = blobName(key, digest)
        if (!st.exists(name)) { st.writeNew(name) { out -> file.inputStream().use { it.copyTo(out) } }; layout.noteSize(name, file.length()) }
        if (st.input(name).sha256() != digest) throw IOException("Image verification failed")
        return name
    }

    private suspend fun saveChapter(key: String, html: String, site: String, headers: Map<String, String>, localImage: (String) -> File? = { null }): Int {
        val blocks = HtmlBlocks.parse(html, site)
        ContentGuard.chapter(html, blocks)
        val st = layout.currentForDownload()
        val images = linkedMapOf<String, String>()
        var failed = 0
        // Never remove files of a committed chapter here.
        st.delete(chapterName(key)); st.delete(manifestName(key))
        try {
            if (_includeImages.value) {
                val urls = blocks.filterIsInstance<Block.Image>().map { it.url }
                    .filter { it.startsWith("http") }.distinct()
                val translated = runCatching { translationManifest(st, key) }.getOrDefault(emptyMap())
                for (url in urls) {
                    val existing = translated[sha1(url)]
                    if (existing != null && st.exists(existing)) {
                        images[sha1(url)] = existing
                        continue
                    }
                    val tmp = File.createTempFile("image-", ".tmp", appContext.cacheDir)
                    try {
                        val local = localImage(url)
                        if (local != null) images[sha1(url)] = putBlob(st, key, local)
                        else {
                            val req = Request.Builder().url(url).apply { SourceImages.headers(site, headers).forEach { (k, v) -> header(k, v) } }.build()
                            imageClient.newCall(req).useResponse { r ->
                                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                                val body = r.body ?: throw IOException("Empty response")
                                if (body.contentLength() > MAX_ILLUSTRATION_BYTES) throw IOException("Illustration too large")
                                body.byteStream().use { copyIllustration(it, tmp) }
                            }
                            images[sha1(url)] = putBlob(st, key, tmp)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failed++; AppLog.e("download", "Image download failed", e) }
                    finally { tmp.delete() }
                }
            }
            writeChapter(st, key, html, images, site)
        } catch (e: Throwable) {
            runCatching { st.delete(chapterName(key)); st.delete(manifestName(key)); collectUnused(st) }; layout.invalidateInventory()
            throw e
        }
        return failed
    }

    private fun writeChapter(st: DownloadStorage, key: String, html: String, images: Map<String, String>, site: String) {
        val metadata = if (images.isEmpty()) "" else "<!--sakura-images:${android.util.Base64.encodeToString(JSONObject(images).toString().toByteArray(), android.util.Base64.NO_WRAP)}-->\n"
        val savedHtml = "<!--sakura-key:" + android.util.Base64.encodeToString(key.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP) + "-->\n" + "<!--sakura-site:" + android.util.Base64.encodeToString(site.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP) + "-->\n" + html
        val bytes = (metadata + savedHtml).toByteArray(Charsets.UTF_8)
        st.writeNew(chapterName(key)) { it.write(bytes) }
        check(readHtml(st, key) == savedHtml) { "Chapter verification failed" }
        layout.noteSize(chapterName(key), bytes.size.toLong())
    }

    private suspend fun copyIllustration(input: InputStream, target: File) {
        val context = currentCoroutineContext()
        target.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_ILLUSTRATION_BYTES) throw IOException("Illustration too large")
                output.write(buffer, 0, n)
            }
            if (total == 0L) throw IOException("Empty illustration")
        }
    }

    private fun readHtml(st: DownloadStorage, key: String): String =
        st.input(chapterName(key)).bufferedReader(Charsets.UTF_8).use { it.readText() }.let { text ->
            if (text.startsWith("<!--sakura-images:")) text.substringAfter('\n') else text
        }

    data class Sizes(val text: Long = 0, val images: Long = 0)

    fun refreshInventory() { layout.invalidateInventory(); _revision.update { it + 1 } }
    suspend fun textSizes(keys: Collection<String>): Map<String, Long> = withContext(Dispatchers.IO) {
        val inventory = layout.inventory()
        keys.associateWith { (inventory[chapterName(it)] ?: 0L) + (inventory[manifestName(it)] ?: 0L) }
    }
    /** Count each shared image only once. */
    suspend fun sizesOf(keys: Collection<String>): Sizes =
        sizesByNovel(mapOf("" to keys)).getValue("")

    /** One inventory pass for the entire storage screen, instead of a full scan for every novel. */
    suspend fun sizesByNovel(keysByNovel: Map<String, Collection<String>>): Map<String, Sizes> = withContext(Dispatchers.IO) {
        if (keysByNovel.values.all { it.isEmpty() }) {
            return@withContext keysByNovel.mapValues { Sizes() }
        }
        val inventory = layout.inventory()
        val folderOwners = HashMap<String, MutableSet<String>>()
        val textBytes = keysByNovel.mapValues { (novel, keys) ->
            var text = 0L
            for (key in keys) {
                if (key in _state.value) text += (inventory[chapterName(key)] ?: 0L) + (inventory[manifestName(key)] ?: 0L)
                folderOwners.getOrPut(layout.path(key)) { HashSet() }.add(novel)
            }
            text
        }
        val imageBytes = HashMap<String, Long>()
        for ((name, bytes) in inventory) {
            var marker = name.indexOf("/_images/")
            // Support nested paths as before; a file counts at most once for each novel.
            var counted: MutableSet<String>? = null
            while (marker >= 0) {
                val owners = folderOwners[name.substring(0, marker)]
                if (owners != null) {
                    val seen = counted ?: HashSet<String>().also { counted = it }
                    for (owner in owners) {
                        if (seen.add(owner)) imageBytes[owner] = (imageBytes[owner] ?: 0L) + bytes
                    }
                }
                marker = name.indexOf("/_images/", marker + 1)
            }
        }
        textBytes.mapValues { (novel, text) -> Sizes(text, imageBytes[novel] ?: 0L) }
    }

    fun removeNovel(pluginId: String, novelPath: String) = remove(_state.value.filter { it.startsWith("$pluginId|$novelPath|") })

    suspend fun imageFiles(key: String, urls: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyMap()
        try {
                layout.access { st ->
                val original = if (key in _state.value) runCatching { manifest(st, key) }.getOrDefault(emptyMap()) else emptyMap()
                val translated = runCatching { translationManifest(st, key) }.getOrDefault(emptyMap())
                val cache = File(appContext.cacheDir, "download-images").apply { mkdirs() }
                val result = linkedMapOf<String, String>()
                for (url in urls.distinct()) {
                    try {
                        val hash = sha1(url)
                        val name = original[hash]?.takeIf(st::exists) ?: translated[hash]?.takeIf(st::exists)
                        val local = if (name == null) null else st.localFile(name) ?: run {
                            val target = File(cache, sha1(name) + ".bin")
                            if (!target.isFile) {
                                val tmp = File.createTempFile("image-", ".tmp", cache)
                                try {
                                    st.input(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                                    if (!tmp.renameTo(target)) throw IOException("Cannot cache image")
                                } finally { tmp.delete() }
                            }
                            target.setLastModified(System.currentTimeMillis())
                            target
                        }
                        local?.let { result[url] = it.absolutePath }
                    } catch (e: Exception) { AppLog.w("download", "Local image unavailable", e) }
                }
                val files = cache.listFiles().orEmpty().filter { it.isFile }
                var size = files.sumOf { it.length() }
                val limit = 64L * 1024 * 1024
                if (size > limit) {
                    // Keep the currently opened chapter intact; prune only older temporary copies.
                    val keep = result.values.toSet()
                    for (file in files.sortedBy { it.lastModified() }) {
                        if (size <= limit) break
                        if (file.absolutePath !in keep) { val bytes = file.length(); if (file.delete()) size -= bytes }
                    }
                }
                result
                }
        } catch (e: Exception) {
            AppLog.w("download", "Download storage unavailable", e)
            emptyMap()
        }
    }

    /** Both the original and translation own independent references to the same image blobs. */
    internal suspend fun saveTranslationImages(
        key: String, urls: List<String>, site: String, headers: Map<String, String>, localFiles: Map<String, String>,
        stillTranslated: () -> Boolean,
    ): Int = withContext(Dispatchers.IO) {
        val wanted = urls.filter { it.startsWith("https://") || it.startsWith("http://") }.distinct()
        if (wanted.isEmpty() || !stillTranslated()) return@withContext 0
        val networkNeeded = runCatching {
            layout.access { st ->
                val translated = translationManifest(st, key)
                val original = if (key in _state.value) manifest(st, key) else emptyMap()
                wanted.any { url ->
                    val id = sha1(url)
                    localFiles[url]?.let { File(it).isFile } != true &&
                        translated[id]?.let(st::exists) != true && original[id]?.let(st::exists) != true
                }
            }
        }.getOrDefault(true)
        val networkAllowed = networkNeeded && allowTranslationImageNetwork(key)
        fetchLock.withLock {
            if (!stillTranslated()) return@withLock 0
            if (_maintenance.value) return@withLock wanted.size
            val st = layout.currentForDownload()
            val mapping = try { translationManifest(st, key).filterValues(st::exists).toMutableMap() }
                catch (e: Exception) { AppLog.w("translate", "Cannot read illustration references"); return@withLock wanted.size }
            val original = if (key in _state.value) runCatching { manifest(st, key) }.getOrDefault(emptyMap()) else emptyMap()
            var failed = 0
            for (url in wanted) {
                ensureActive()
                if (!stillTranslated()) break
                val id = sha1(url)
                if (mapping[id]?.let(st::exists) == true) continue
                try {
                    val existing = original[id]?.takeIf(st::exists)
                    if (existing != null) {
                        // Only the small reference file is written; no network or second image file.
                        mapping[id] = existing
                    } else {
                        val local = localFiles[url]?.let(::File)?.takeIf { it.isFile }
                        if (local == null && !networkAllowed) { failed++; continue }
                        val tmp = File.createTempFile("translation-image-", ".tmp", appContext.cacheDir)
                        try {
                            if (local != null) local.inputStream().use { copyIllustration(it, tmp) }
                            else {
                                val request = Request.Builder().url(url).apply { SourceImages.headers(site, headers).forEach { (k, v) -> header(k, v) } }.build()
                                imageClient.newCall(request).useResponse { response ->
                                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                                    val body = response.body ?: throw IOException("Empty illustration")
                                    val type = body.contentType()
                                    if (type != null && type.type != "image" && !(type.type == "application" && type.subtype == "octet-stream"))
                                        throw IOException("Unexpected illustration response")
                                    if (body.contentLength() > MAX_ILLUSTRATION_BYTES) throw IOException("Illustration too large")
                                    body.byteStream().use { copyIllustration(it, tmp) }
                                }
                            }
                            ensureActive()
                            mapping[id] = putBlob(st, key, tmp)
                        } finally { tmp.delete() }
                    }
                    saveTranslationManifest(st, key, mapping)
                    _revision.update { it + 1 }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    mapping.remove(id)
                    failed++
                    AppLog.w("translate", "Illustration save failed: ${e.javaClass.simpleName}")
                }
            }
            failed
        }
    }

    /** Serialize translation deletion with original downloads, image writes and storage moves. */
    internal suspend fun mutateTranslationFiles(collectImages: Boolean = true, action: (DownloadStorage) -> Unit) = withContext(Dispatchers.IO) {
        layout.mutate { fetchLock.withLock {
            try {
                layout.access { st ->
                    action(st)
                    if (collectImages) collectUnused(st)
                }
            } finally { _revision.update { it + 1 } }
        } }
    }

    fun remove(keys: Collection<String>) {
        if (_maintenance.value) return
        scope.launch {
            try { removeNow(keys) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                AppLog.e("download", "Failed to delete downloads", e)
                _errors.tryEmit(uiText(R.string.ui_025))
            }
        }
    }

    internal suspend fun removeLocalRevisionChapters(keys: Set<String>) {
        if (keys.isEmpty()) return
        state
        layout.recoverRegistries()
        fetchLock.withLock { reconcileIndex() }
        removeNow(keys)
        _failures.update { list -> list.filterNot { it.key in keys } }
    }

    internal suspend fun removeNovelNow(pluginId: String, path: String) {
        val prefix = "$pluginId|$path|"
        state // initialize the index and its normal recovery job
        if (pluginId == dev.sakura.plugin.LocalNovelSource.ID) {
            layout.recoverRegistries()
            fetchLock.withLock { reconcileIndex() }
        }
        removeNow(state.value.filter { it.startsWith(prefix) }, collectImages = pluginId != dev.sakura.plugin.LocalNovelSource.ID || !LocalBookDeletion.blocked("$pluginId|$path"))
        _failures.update { it.filterNot { failure -> failure.key.startsWith(prefix) } }
    }

    internal suspend fun forgetLocalStorage(pluginId: String, path: String) = withContext(Dispatchers.IO) {
        require(pluginId == dev.sakura.plugin.LocalNovelSource.ID)
        fetchLock.withLock {
            check(!_maintenance.value)
            layout.forgetLocalRegistry("$pluginId|$path")
            _revision.update { it + 1 }
        }
    }

    suspend fun delete(keys: Collection<String>): RemovalResult = withContext(Dispatchers.IO) {
        val requested = keys.toSet().intersect(state.value)
        try {
            removeNow(requested)
            RemovalResult(requested.size)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            AppLog.e("download", "Cannot delete downloads", error)
            val remaining = try {
                fetchLock.withLock { reconcileIndex() }
                requested.intersect(_state.value).size
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { requested.size }
            RemovalResult(requested.size - remaining, remaining, cleanupFailed = remaining == 0)
        }
    }

    private suspend fun removeNow(keys: Collection<String>, collectImages: Boolean = true) = withContext(Dispatchers.IO) {
        fetchLock.withLock {
            check(!_maintenance.value) { "Storage maintenance active" }
            try {
                layout.access { st ->
                    for (key in keys) {
                        if (key !in _state.value) continue
                        st.delete(chapterName(key))
                        layout.noteSize(chapterName(key), null)
                        st.delete(manifestName(key))
                        layout.noteSize(manifestName(key), null)
                        commitIndex(_state.value - key)
                    }
                    if (collectImages) collectUnused(st)
                }
            } finally { _revision.update { it + 1 } }
        }
    }

    private fun collectUnused(st: DownloadStorage) {
        val used = _state.value.flatMap { key ->
            check(st.exists(chapterName(key))) { "Incomplete storage listing" }
            manifest(st, key).values
        }.toMutableSet()
        val registered = layout.registeredPaths()
        val names = st.inventory().keys
        // Fail closed on a malformed translation manifest: never delete a potentially referenced blob.
        for (name in names) {
            val parent = name.substringBeforeLast('/')
            if (parent.substringAfterLast('/') != "_translated" || parent.substringBeforeLast('/') !in registered ||
                !name.substringAfterLast('/').matches(Regex("[a-f0-9]{40}\\.images\\.json"))) continue
            used.addAll(readImageMap(st, name, parent.substringBeforeLast('/')).values)
        }
        val owned = registered.map { "$it/_images" }.toSet()
        names.filter { imageLeaf.matches(it.substringAfterLast('/')) && it.substringBeforeLast('/') in owned && it !in used }.forEach {
            st.delete(it); layout.noteSize(it, null)
        }
    }

    suspend fun read(key: String): String? = withContext(Dispatchers.IO) {
        layout.access { st ->
            if (key !in _state.value) null else runCatching {
                if (st.exists(chapterName(key))) readHtml(st, key) else null
            }.getOrNull()
        }
    }

    private fun reconcileIndex() {
        layout.access { storage ->
            val existing = storage.inventory().keys
            val recovered = (layout.registeredChapterKeys() + _state.value).filterTo(linkedSetOf()) { key ->
                runCatching { chapterName(key) in existing }.getOrDefault(false)
            }
            if (recovered != _state.value) commitIndex(recovered)
        }
    }

    suspend fun repairStorage() = maintain {
        layout.recoverRegistries(force = true)
        reconcileIndex()
    }

    suspend fun moveTo(tree: Uri?) = withContext(Dispatchers.IO) {
        indexRecovery.join()
        synchronized(queueLock) {
            check(_busy.value.isEmpty() && _maintenance.compareAndSet(false, true)) { "Downloads are active" }
        }
        try {
            fetchLock.withLock { check(_busy.value.isEmpty()) } // Drain existing writes, leave reads available.
            layout.mutate { layout.moveTo(tree) }
        } finally { _maintenance.value = false; _revision.update { it + 1 } }
    }

    private suspend fun maintain(action: suspend () -> Unit) = withContext(Dispatchers.IO) {
        synchronized(queueLock) {
            check(_busy.value.isEmpty() && _maintenance.compareAndSet(false, true)) { "Downloads are active" }
        }
        try { fetchLock.withLock { check(_busy.value.isEmpty()); action() } }
        finally { _maintenance.value = false; _revision.update { it + 1 } }
    }

    private fun commitIndex(keys: Set<String>) {
        val stream = atomicIndex.startWrite()
        try {
            stream.write(JSONArray(keys.toList()).toString().toByteArray())
            atomicIndex.finishWrite(stream)
        } catch (e: Throwable) {
            atomicIndex.failWrite(stream)
            throw e
        }
        _state.value = keys
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun load(): Set<String> = runCatching {
        val a = JSONArray(String(atomicIndex.readFully(), Charsets.UTF_8))
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrDefault(emptySet())
}

private const val MAX_ILLUSTRATION_BYTES = 20L * 1024 * 1024
