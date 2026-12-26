package dev.sakura.app.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.plugin.HttpBridge
import dev.sakura.plugin.JsAssets
import dev.sakura.plugin.LocalNovelSource
import dev.sakura.plugin.PluginRepository
import dev.sakura.plugin.PluginStorage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okio.buffer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Local book + in-process HTTP fixtures only. No JS plugin or QuickJS is evaluated. */
@RunWith(AndroidJUnit4::class)
class TranslationCancellationAndroidTest {
    @Test fun cancellingImagesRetainsTranslatedTextAndDoesNotDownloadOriginal() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val token = java.util.UUID.randomUUID().toString()
        val root = File(base.cacheDir, "cancel-221-$token").apply { mkdirs() }
        val preferenceNames = mutableSetOf<String>()
        val context = object : android.content.ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                val isolated = "fixture-$token-$name"
                preferenceNames.add(isolated)
                return base.getSharedPreferences(isolated, mode)
            }
        }
        val imageStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val images = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.request().url.host == "images.test.invalid") {
                images.incrementAndGet()
                val body = object : okhttp3.ResponseBody() {
                    override fun contentType() = "image/png".toMediaType()
                    override fun contentLength() = -1L
                    private val stream = object : okio.Source {
                        override fun timeout() = okio.Timeout.NONE
                        override fun close() { }
                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                            imageStarted.countDown()
                            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                            while (!chain.call().isCanceled() && System.nanoTime() < deadline && !release.await(50, TimeUnit.MILLISECONDS)) { }
                            throw IOException("Fixture image body cancelled")
                        }
                    }.buffer()
                    override fun source() = stream
                }
                return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
            }
            check(chain.request().url.host == "generativelanguage.googleapis.com") { "Unexpected network request in local test" }
            val text = "Это проверочный перевод достаточно длинного предложения, который сохраняется перед загрузкой иллюстраций и остаётся доступным после отмены операции."
            val payload = JSONObject().put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
                .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "<s i='0'>$text</s>"))))))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toString().toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repo = PluginRepository(context, HttpBridge(http), PluginStorage(context), JsAssets(context))
        val library = LibraryRepository(context)
        val novels = NovelCache(context)
        val layout = NovelDownloadStorage(context, repo, novels, library)
        val operations = OperationHistory(context)
        val downloads = ChapterDownloads(context, repo, http, layout, operations)
        downloads.setMobileMode("always")
        downloads.network.edit().putBoolean("skipConnection", true).commit()
        val preferences = TranslationPrefs(context)
        preferences.update { it.copy(provider = Provider.GEMINI.id, keys = mapOf(Provider.GEMINI.id to "fixture-key"),
            retryEnabled = false, saveIllustrations = true) }
        val translator = ChapterTranslator(preferences, http)
        val translations = TranslationCache(context, layout, operations, downloads, translator)
        val notifier = Notifier(context, AppThemePrefs(context))
        val queue = TranslationQueue(repo, downloads, translator, translations, preferences, notifier, novels)
        val id = "00000000-0000-0000-0000-000000000221"
        val chapter = "$id/1"
        val key = BookmarkRepository.key(LocalNovelSource.ID, id, chapter)
        try {
            val directory = File(root, "local_novels/$id").apply { mkdirs() }
            File(directory, "novel.json").writeText("""{"title":"Fixture","chapters":["One"],"originalRetained":false}""")
            File(directory, "chapter-1.html").writeText("<p>This is a sufficiently long source paragraph used to verify that translated text survives cancellation while the application is saving illustrations.</p>" +
                (1..3).joinToString("") { "<img src='https://images.test.invalid/$it.png'>" })
            novels.put(LocalNovelSource.ID, id, repo.novelSource(LocalNovelSource.ID).parseNovel(id), emptyMap())
            queue.translate(LocalNovelSource.ID, id, listOf(chapter))
            assertTrue("The fixture never reached the illustration stage", imageStarted.await(15, TimeUnit.SECONDS))
            queue.cancelAll()
            withTimeout(5_000) { queue.busy.first { it.isEmpty() } }
            assertEquals(TranslationPhase.CANCELLED, queue.operations.value[key]?.phase)
            assertTrue(translations.get(key)?.complete == true)
            assertTrue(downloads.state.value.isEmpty())
            assertEquals(1, images.get())
        } finally {
            release.countDown()
            queue.cancelAll()
            withTimeout(5_000) { queue.busy.first { it.isEmpty() } }
            operations.flush(); library.flush(); novels.clearPages(); repo.close()
            notifier.cancelTranslateQueue()
            root.deleteRecursively()
            preferenceNames.forEach(base::deleteSharedPreferences)
            http.dispatcher.executorService.shutdown()
        }
    }
}
