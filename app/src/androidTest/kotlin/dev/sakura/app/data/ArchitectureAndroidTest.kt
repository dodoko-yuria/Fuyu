package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.plugin.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Files, preferences and fake SAF documents only. Never evaluates a source or QuickJS. */
@RunWith(AndroidJUnit4::class)
class ArchitectureAndroidTest {
    private fun isolated(test: suspend (Context, File) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "architecture-221-" + UUID.randomUUID()).apply { mkdirs() }
        val prefix = UUID.randomUUID().toString()
        val names = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(root, "no_backup").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            override fun getApplicationInfo() = android.content.pm.ApplicationInfo(base.applicationInfo).apply { dataDir = root.path }
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                names.add(name); return base.getSharedPreferences(prefix + name, mode)
            }
        }
        try { test(context, root) }
        finally { BackupManager(context).awaitCleanup(); names.forEach { base.deleteSharedPreferences(prefix + it) }; root.deleteRecursively() }
    }
    @Test fun globalCategoryMigrationAndUserSettingsSurviveReload() = isolated { context, _ ->
        val key = libraryKey("source", "book")
        val second = libraryKey("source", "other")
        val legacy = JSONObject().put("c", org.json.JSONArray(listOf(
            JSONObject().put("i", "reading").put("n", "Reading"),
            JSONObject().put("i", UNCATEGORIZED_ID).put("n", "Uncategorized"),
            JSONObject().put("i", "later").put("n", "Later")
        ))).put("a", JSONObject().put(key, org.json.JSONArray(listOf("reading", UNCATEGORIZED_ID))))
            .put("p", JSONObject().put(UNCATEGORIZED_ID, org.json.JSONArray(listOf(second)))
                .put("reading", org.json.JSONArray(listOf(key))))
            .put("hidden", org.json.JSONArray(listOf(UNCATEGORIZED_ID)))
        File(context.filesDir, "categories.json").writeText(legacy.toString())
        val repo = CategoryRepository(context)
        assertEquals(listOf(ALL_LIBRARY_ID, "reading", "later"), repo.state.value.visible)
        assertEquals(setOf("reading"), repo.state.value.membership(key))
        assertEquals(setOf(ALL_LIBRARY_ID), repo.state.value.membership(second))
        assertEquals(listOf(second), repo.state.value.pins[ALL_LIBRARY_ID])
        assertEquals(listOf(key), repo.state.value.pins["reading"])
        repo.move(ALL_LIBRARY_ID, 1)
        repo.rename(ALL_LIBRARY_ID, "Invalid")
        repo.delete(ALL_LIBRARY_ID)
        repo.move("later", -1)
        repo.edit("reading", "Reading", 2, false, false)
        repo.setSort(ALL_LIBRARY_ID, 1)
        repo.setHidden(ALL_LIBRARY_ID, true)
        repo.flush()
        val restored = CategoryRepository(context)
        val state = restored.state.value
        assertEquals(listOf(ALL_LIBRARY_ID, "later", "reading"), state.categories.map { it.id })
        assertEquals(setOf(ALL_LIBRARY_ID, "reading"), state.hidden)
        assertEquals(1, state.categories.first().sort)
        assertEquals(2, state.categories.last().sort)
        assertFalse(state.categories.last().tracking)
        assertFalse(state.tracks(key, emptySet()))
        assertTrue(state.tracks(second, emptySet()))
        assertFalse(state.tracks(second, setOf(UNCATEGORIZED_ID)))
        restored.applyMembership(listOf(key, second), mapOf("later" to true))
        assertTrue(restored.state.value.tracks(key, emptySet()))
        assertTrue(restored.state.value.tracks(key, setOf("reading")))
        assertEquals(setOf("reading", "later"), restored.state.value.assign[key])
        assertEquals(setOf("later"), restored.state.value.assign[second])
        restored.removeFromCategory("reading", listOf(key))
        assertEquals(setOf("later"), restored.state.value.assign[key])
        assertFalse(restored.state.value.pins.containsKey("reading"))
        restored.delete("later")
        assertEquals(setOf(ALL_LIBRARY_ID), restored.state.value.membership(key))
        assertEquals(setOf(ALL_LIBRARY_ID), restored.state.value.membership(second))
        restored.setHidden(ALL_LIBRARY_ID, false)
        restored.setHidden(ALL_LIBRARY_ID, true)
        assertEquals(listOf(ALL_LIBRARY_ID), restored.state.value.visible)
        assertEquals(setOf("reading"), restored.state.value.defaultCategory())
        restored.flush()
        assertEquals(listOf(ALL_LIBRARY_ID), CategoryRepository(context).state.value.visible)
    }

    @Test fun slowPersistenceDoesNotHoldRepositoryStateMonitor() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val state = MutableStateFlow(0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val written = mutableListOf<Int>()
        val writer = ConflatedSnapshotWriter(scope, { state.value }) { value ->
            if (value == 1) { started.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            written.add(value)
        }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            state.updateRepository { 1 }
            val saving = scope.async { writer.flush() }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            executor.submit { state.updateRepository { 2 } }.get(2, TimeUnit.SECONDS)
            release.countDown(); saving.await(); writer.flush()
            assertEquals(listOf(1, 2), written)
        } finally { release.countDown(); executor.shutdownNow(); scope.cancel() }
    }
    @Test fun selectedBranchCountsAndNavigationSurvivePageCacheClearing() = isolated { context, _ ->
        fun chapter(path: String, branch: String?) = ChapterItem(path, path, null, null, branch)
        val novel = NovelDetails("Book", "book", null, null, null, null, emptyList(), NovelStatus.Unknown, null,
            listOf(chapter("a1", "A"), chapter("a2", "A"), chapter("b1", "B"), chapter("unnamed", null)))
        val cache = NovelCache(context)
        val library = LibraryRepository(context)
        val history = HistoryRepository(context)
        val prefs = NovelPrefs(context)
        library.add(LibraryItem("fixture", "book", "Book", null, emptyMap(), 2, 1))
        library.setRead("fixture", "book", listOf("a1", "a2", "b1"), true)
        cache.put("fixture", "book", novel, emptyMap())
        cache.catalog.flush("fixture|book")
        library.flush()
        val counts = ReadingCounts(library, history, cache, prefs)
        withTimeout(10_000) { counts.counts.first { it["fixture|book"] == ChapterProgress(2, 2) } }
        prefs.setTranslator("fixture", "book", "")
        withTimeout(10_000) { counts.counts.first { it["fixture|book"] == ChapterProgress(1, 0) } }
        cache.clearPages()
        assertNull(cache.get("fixture", "book"))
        val offline = ChapterCatalog(context).get("fixture", "book")!!
        assertEquals(novel.chapters, offline.chapters)
        val branches = dev.sakura.app.ui.novel.translatorsOf(offline.chapters)
        assertEquals(listOf("unnamed"), dev.sakura.app.ui.novel.visibleChapters(offline.chapters, branches, "").map { it.path })
    }
    @Test fun translatedChapterOpensAndNavigatesWithoutTheSourceOrPageCache() = isolated { context, _ ->
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val http = okhttp3.OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet(); throw java.io.IOException("No network in offline reader regression")
        }.build()
        val repo = PluginRepository(context, HttpBridge(http), PluginStorage(context), JsAssets(context))
        val library = LibraryRepository(context)
        val history = HistoryRepository(context)
        val cache = NovelCache(context)
        val novel = NovelDetails("Offline book", "book", null, null, null, null, emptyList(), NovelStatus.Unknown, null,
            listOf(ChapterItem("One", "one", null, 1.0, null), ChapterItem("Two", "two", null, 2.0, null)))
        cache.catalog.offer("missing-source", "book", novel, "https://example.test/")
        cache.catalog.flush("missing-source|book")
        library.add(LibraryItem("missing-source", "book", novel.name, null, emptyMap(), 2, 1))
        val layout = NovelDownloadStorage(context, repo, cache, library)
        val operations = OperationHistory(context)
        val downloads = ChapterDownloads(context, repo, http, layout, operations)
        val settings = TranslationPrefs(context)
        val translator = ChapterTranslator(settings, http)
        val translations = TranslationCache(context, layout, operations, downloads, translator)
        val key = BookmarkRepository.key("missing-source", "book", "one")
        translations.put(key, settings.state.value.fingerprint(), listOf("Сохранённый текст."), "<p>Saved text.</p>", listOf("Saved text."), "ru")
        cache.clearPages()
        val notifier = Notifier(context, AppThemePrefs(context))
        val bookmarks = BookmarkRepository(context)
        val positions = PositionRepository(context)
        val categories = CategoryRepository(context)
        val overrides = OverridesRepository(context)
        val novelPrefs = NovelPrefs(context)
        val stats = ReadingStats(context)
        val queue = TranslationQueue(repo, downloads, translator, translations, settings, notifier, cache)
        val revisions = LocalBookRevisionState(library, history, bookmarks, positions, stats, downloads, translations, operations, queue, translator)
        val deletion = LocalBookDeletion(LocalNovelImporter(context, library, cache, layout, revisions), library, downloads,
            translations, queue, translator, cache, history, bookmarks, positions, categories, overrides,
            novelPrefs, settings, operations, stats)
        val store = androidx.lifecycle.ViewModelStore()
        lateinit var card: dev.sakura.app.ui.novel.NovelViewModel
        lateinit var vm: dev.sakura.app.ui.reader.ReaderViewModel
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            instrumentation.runOnMainSync {
                card = dev.sakura.app.ui.novel.NovelViewModel(androidx.lifecycle.SavedStateHandle(mapOf("pluginId" to "missing-source", "path" to "book")),
                    repo, cache, library, overrides, bookmarks, novelPrefs, downloads, translations, queue, categories, deletion, stats)
                store.put("novel", card)
            }
            val cardState = withTimeout(20_000) { card.state.first { !it.loading && (it.warning != null || it.error != null) } }
            assertNull(cardState.error)
            assertEquals(2, cardState.novel!!.chapters.size)
            instrumentation.runOnMainSync {
                vm = dev.sakura.app.ui.reader.ReaderViewModel(androidx.lifecycle.SavedStateHandle(mapOf("pluginId" to "missing-source", "novelPath" to "book", "chapterPath" to "one")),
                    repo, cache, library, history, PositionRepository(context), BookmarkRepository(context), downloads,
                    translator, settings, translations, Notifier(context, AppThemePrefs(context)), ReaderPrefs(context), ReadingStats(context))
                store.put("reader", vm)
            }
            val loaded = withTimeout(20_000) { vm.state.first { !it.loading && (it.chapters.size == 2 || it.error != null) } }
            assertNull(loaded.error)
            assertEquals("two", loaded.nextPath)
            assertEquals("One", loaded.title)
            assertEquals(sourceOrigin("https://example.test/"), loaded.baseUrl)
            assertNotNull(loaded.translated)
            assertFalse(key in downloads.state.value)
            assertEquals(0, requests.get())
            assertEquals("one", history.state.value.single().chapterPath)
            instrumentation.runOnMainSync { store.clear() }
            history.flush()
            assertEquals("one", HistoryRepository(context).state.value.single().chapterPath)
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            library.flush(); history.flush(); operations.flush(); cache.clearPages(); repo.close()
            http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll()
        }
    }
    @Test fun readyImportCompletesRegistrationWithoutAnArchive() = isolated { context, _ ->
        val id = UUID.randomUUID().toString()
        val stage = "." + UUID.randomUUID()
        val directory = File(LocalNovelSource.root(context), stage).apply { mkdirs() }
        File(directory, "novel.json").writeText("""{"title":"Recovered","chapters":["One"],"originalRetained":false}""")
        File(directory, "chapter-1.html").writeText("<p>Preserved text</p>")
        val journals = File(context.noBackupFilesDir, "local_imports").apply { mkdirs() }
        File(journals, UUID.randomUUID().toString() + ".json").writeText(JSONObject().put("v", 1).put("id", id)
            .put("staging", stage).put("temporary", "novel-fixture.import").put("phase", "ready").toString())
        val library = LibraryRepository(context)
        val cache = NovelCache(context)
        val repo = PluginRepository(context, HttpBridge(okhttp3.OkHttpClient()), PluginStorage(context), JsAssets(context))
        val layout = NovelDownloadStorage(context, repo, cache, library)
        val operations = OperationHistory(context)
        val downloads = ChapterDownloads(context, repo, okhttp3.OkHttpClient(), layout, operations)
        val translations = TranslationCache(context, layout, operations, downloads)
        val revisions = LocalBookRevisionState(library, HistoryRepository(context), BookmarkRepository(context),
            PositionRepository(context), ReadingStats(context), downloads, translations, operations)
        val importer = LocalNovelImporter(context, library, cache, layout, revisions)
        try {
            importer.recoverImports(); importer.recoverImports()
            assertEquals(id, LibraryRepository(context).state.value.items.single().path)
            assertEquals("<p>Preserved text</p>", File(LocalNovelSource.root(context), "$id/chapter-1.html").readText())
            assertTrue(journals.listFiles().orEmpty().isEmpty())
            assertFalse(File(context.filesDir, "Sakura/downloads/local_novel").exists())
        } finally { cache.clearPages(); repo.close() }
    }
    @Test fun damagedHistoryDoesNotBlockIndependentBookmarks() = isolated { context, _ ->
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("dev.sakura.app.test.documents", "root")
        val document = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree)!!
            .createFile("application/zip", "selective-" + UUID.randomUUID() + ".zip")!!
        try {
            context.contentResolver.openOutputStream(document.uri)!!.use { output -> ZipOutputStream(output).use { zip ->
                fun entry(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
                entry("sakura-backup-v2.json", """{"format":2,"sections":["history","bookmarks"]}""")
                entry("files/history.json", "{}")
                entry("files/bookmarks.json", """["fixture|book|chapter"]""")
            } }
            val manager = BackupManager(context)
            val prepared = manager.prepare(document.uri)
            assertTrue(BackupGroup.History in prepared.preview.invalid)
            assertEquals(setOf(BackupGroup.Bookmarks), prepared.preview.counts.keys)
            manager.scheduleRestore(prepared, setOf(BackupGroup.Bookmarks)); manager.applyPending()
            assertEquals("[\"fixture|book|chapter\"]", File(context.filesDir, "bookmarks.json").readText())
            assertFalse(File(context.filesDir, "history.json").exists())
        } finally { document.delete() }
    }
    @Test fun legacyAbsoluteCoverIsRebasedWithinTheNewInstallation() = isolated { context, _ ->
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("dev.sakura.app.test.documents", "root")
        val document = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree)!!
            .createFile("application/zip", "cover-" + UUID.randomUUID() + ".zip")!!
        try {
            context.contentResolver.openOutputStream(document.uri)!!.use { output -> ZipOutputStream(output).use { zip ->
                fun entry(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
                entry("sakura-backup-v2.json", """{"format":2,"sections":["library"]}""")
                entry("files/overrides.json", """{"fixture|book":{"c":"/data/user/123/old.install/files/covers/cover.png"}}""")
                entry("files/covers/cover.png", "fixture image")
            } }
            val manager = BackupManager(context)
            val prepared = manager.prepare(document.uri)
            manager.scheduleRestore(prepared, setOf(BackupGroup.Library)); manager.applyPending()
            val overrides = OverridesRepository(context)
            assertEquals(File(context.filesDir, "covers/cover.png").canonicalPath, overrides.get("fixture", "book")!!.coverFile)
            assertEquals("covers/cover.png", JSONObject(File(context.filesDir, "overrides.json").readText()).getJSONObject("fixture|book").getString("c"))
        } finally { document.delete() }
    }
    @Test fun networkBackupContainsOnlyApprovedSettingsAndRetainsLocalSecretsOnRestore() = isolated { context, root ->
        val prefs = context.getSharedPreferences("sakura_network", Context.MODE_PRIVATE)
        prefs.edit().putString("dohProvider", "quad9").putString("downloads", "wifi")
            .putString("proxyHost", "private-fixture").putString("sourceCertificate", "certificate-fixture").commit()
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("dev.sakura.app.test.documents", "root")
        val document = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree)!!
            .createFile("application/zip", "network-" + UUID.randomUUID() + ".zip")!!
        try {
            val manager = BackupManager(context)
            manager.export(document.uri, setOf(BackupGroup.Settings))
            val prepared = manager.prepare(document.uri)
            val snapshot = File(prepared.directory, "prefs/sakura_network.xml").readText()
            assertFalse(snapshot.contains("private-fixture")); assertFalse(snapshot.contains("certificate-fixture"))
            assertTrue(snapshot.contains("quad9"))
            val current = File(root, "shared_prefs/sakura_network.xml").apply { parentFile!!.mkdirs() }
            current.writeText(PreferenceXml.encode(mapOf("proxyHost" to "local-proxy", "sourceCertificate" to "local-certificate", "dohProvider" to "system")))
            manager.scheduleRestore(prepared, setOf(BackupGroup.Settings)); manager.applyPending()
            val restored = PreferenceXml.read(current)
            assertEquals("quad9", restored["dohProvider"])
            assertEquals("local-proxy", restored["proxyHost"])
            assertEquals("local-certificate", restored["sourceCertificate"])
        } finally { document.delete() }
    }
}
