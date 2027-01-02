// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fuyu.app.R
import dev.fuyu.app.UiLanguage
import dev.fuyu.app.data.AppThemePrefs
import dev.fuyu.app.data.roomPreferences
import dev.fuyu.app.manga.*
import dev.fuyu.app.uiText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** Exercises the production home, reader and WebView with a local downloaded chapter. */
@RunWith(AndroidJUnit4::class)
class ReaderBrowserNavigationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun readerAndBrowserReturnToTheSameTitle() {
        val context = compose.activity.applicationContext
        UiLanguage.init(context)
        val repository = MangaRepository(context)
        val onboarding = context.roomPreferences("fuyu_onboarding")
        val wasFinished = onboarding.getBoolean("finished", false)
        onboarding.edit().putBoolean("finished", true).commit()
        val previousEntries = repository.downloads.entries.value
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val requested = CountDownLatch(1)
        val serverThread = thread(isDaemon = true, name = "fixture-http") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                runCatching {
                    socket.use {
                        it.soTimeout = 5000
                        val input = it.getInputStream().bufferedReader()
                        while (true) { val line = input.readLine() ?: break; if (line.isEmpty()) break }
                        val body = "<html><title>Fixture site</title><body>Fixture site</body></html>".toByteArray()
                        it.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(body); flush()
                        }
                        requested.countDown()
                    }
                }
            }
        }
        val source = repository.sources.first()
        val site = "http://127.0.0.1:${server.localPort}/fixture"
        val chapter = MangaChapter(849260034L, "Fixture chapter", 1f, 0, "/chapter", null, 0, null, source)
        val manga = Manga(id = 849260033L, title = "Reader navigation fixture", altTitles = emptySet(),
            url = "/fixture", publicUrl = site, rating = -1f, contentRating = null, coverUrl = null,
            largeCoverUrl = null, tags = emptySet(), state = null, authors = emptySet(),
            description = "Local fixture", chapters = listOf(chapter), source = source)
        val entry = MangaDownload(ShelfEntry.from(manga, false, 0), chapter.id, chapter.url,
            "Fixture chapter", 1, 1, 1)
        val directory = File(context.filesDir, "fuyu_downloads/${entry.key}")
        check(!directory.exists())
        try {
            check(directory.mkdirs())
            val bitmap = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            File(directory, "1.img").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            File(directory, "manifest.json").writeText(JSONObject()
                .put("pages", JSONArray().put(JSONObject().put("id", 1L).put("url", "/page").put("preview", JSONObject.NULL)))
                .put("chapters", JSONArray()).toString())
            repository.downloads.replaceEntries(previousEntries + entry)
            val loader = MangaDetailsLoader(
                session = repository::detailsSession,
                snapshot = { DetailsSnapshot(manga, System.currentTimeMillis()) },
                fetch = { _, _ -> error("The fixture must use its local snapshot") },
                online = { false },
            )
            val vm = MangaViewModel(repository, loader)
            compose.setContent { FuyuHome(AppThemePrefs(context), vm = vm) }
            compose.runOnIdle { vm.openManga(manga) }
            compose.waitUntil(20_000) { vm.state.value.stage == MangaStage.DETAILS }
            compose.onNodeWithTag("details-header").assertIsDisplayed()
            compose.onNodeWithTag("chapter-${chapter.id}").performClick()
            compose.waitUntil(20_000) { vm.state.value.session != null }
            compose.onNodeWithTag("reader-chapters").assertIsDisplayed()
            compose.onNodeWithTag("reader-site").performClick()
            compose.onNodeWithContentDescription(uiText(R.string.web_back)).assertIsDisplayed()
            compose.waitUntil(30_000) { requested.count == 0L }
            compose.onNodeWithContentDescription(uiText(R.string.web_back)).performClick()
            compose.onNodeWithTag("reader-chapters").assertIsDisplayed()
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithTag("details-header").assertIsDisplayed()
            compose.onNodeWithTag("chapter-${chapter.id}").assertIsDisplayed()
            compose.onNodeWithContentDescription(uiText(R.string.ui_174)).performClick()
            compose.onNodeWithText(uiText(R.string.manga_open_site)).performClick()
            compose.onNodeWithContentDescription(uiText(R.string.web_back)).performClick()
            compose.onNodeWithTag("details-header").assertIsDisplayed()
            compose.onNodeWithTag("chapter-${chapter.id}").assertIsDisplayed()
        } finally {
            server.close()
            serverThread.join(2000)
            repository.downloads.replaceEntries(previousEntries)
            onboarding.edit().putBoolean("finished", wasFinished).commit()
            directory.deleteRecursively()
        }
    }
}
