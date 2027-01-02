// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.net.ConnectivityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ScopedRoomPreferencesContext
import dev.fuyu.app.data.roomPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import java.io.File

/** The CI runner also invokes seed and read in separate app processes with network disabled. */
@RunWith(AndroidJUnit4::class)
class DetailsDiskUiTest {
    @Test fun diskCacheAcrossProcess() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = MangaRepository(context).sources.first()
        val title = Manga(id = 1234567, title = "Disk fixture", altTitles = emptySet(),
            url = "/fixture", publicUrl = "https://example.org/fixture", rating = -1f,
            contentRating = null, coverUrl = null, tags = emptySet(), state = null,
            authors = emptySet(), largeCoverUrl = null, description = "Saved details",
            chapters = emptyList(), source = source)
        val dir = File(context.cacheDir, "instrumentation-title-cache")
        val phase = InstrumentationRegistry.getArguments().getString("phase", "both")
        fun cache() = MangaDetailsCache(dir, { name -> source.takeIf { it.name == name } })
        if (phase != "read") {
            dir.deleteRecursively()
            val writer = cache()
            try {
                writer.fetch(title, "session", currentSession = { "session" }) { title }
            } finally { writer.close() }
        }
        if (phase != "seed") {
            val reader = cache()
            try {
                val events = mutableListOf<DetailsEvent>()
                val loader = MangaDetailsLoader(
                    session = { "session" },
                    snapshot = { withContext(Dispatchers.IO) { reader.snapshot(it, "session") } },
                    fetch = { _, _ -> error("Offline cache must not fetch") },
                    online = { false },
                )
                loader.load(title.copy(chapters = null), false, null, events::add)
                assertEquals(title, (events.single() as DetailsEvent.Ready).manga)
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val activeNetwork = connectivity?.activeNetwork != null
                instrumentation.sendStatus(0, android.os.Bundle().apply { putString("activeNetwork", activeNetwork.toString()) })
                if (phase == "read") assertFalse("The process-restart check must run offline", activeNetwork)
                assertNull(reader.snapshot(title, "different-session"))
            } finally { reader.close(); dir.deleteRecursively() }
        }
    }
    @Test fun downloadedDetailsRequireTheOriginalSession() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.cacheDir, "download-session-fixture").apply { deleteRecursively(); mkdirs() }
        val context = object : android.content.ContextWrapper(app), ScopedRoomPreferencesContext {
            override val roomPreferencePrefix = "download-details-test-${System.nanoTime()}:"
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("ui-test-" + name, mode)
        }
        val source = MangaRepository(app).sources.first()
        val title = Manga(id = 1234568, title = "Download fixture", altTitles = emptySet(),
            url = "/fixture", publicUrl = "https://example.org/fixture", rating = -1f,
            contentRating = null, coverUrl = null, tags = emptySet(), state = null,
            authors = emptySet(), largeCoverUrl = null, description = null,
            chapters = emptyList(), source = source)
        val item = MangaDownload(ShelfEntry.from(title, false, 0), 11, "/chapter", "Chapter", 1, 1, 1)
        val manifest = File(directory, "fuyu_downloads/${item.key}/manifest.json")
        manifest.parentFile!!.mkdirs()
        val data = org.json.JSONObject().put("chapters", org.json.JSONArray())
            .put("description", "Private description").put("sourceSession", "account-a")
        manifest.writeText(data.toString())
        val prefs = context.roomPreferences("fuyu_downloads")
        prefs.edit().putString("entries", org.json.JSONArray().put(item.json()).toString()).commit()
        try {
            val downloads = MangaDownloads(context)
            assertEquals("Private description", downloads.details(title, "account-a")?.description)
            assertNull(downloads.details(title, "account-b"))
            data.remove("sourceSession")
            manifest.writeText(data.toString())
            assertNull(downloads.details(title, "account-a"))
            assertTrue(manifest.isFile)
        } finally {
            AppPreferences.clearScopedDataForTests(context)
            directory.deleteRecursively()
        }
    }

}
