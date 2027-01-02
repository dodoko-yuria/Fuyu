// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fuyu.app.data.AppPreferences
import dev.fuyu.app.data.ScopedRoomPreferencesContext
import dev.fuyu.app.data.roomPreferences
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Each test owns its files and preferences. Production data is never cleared. */
internal class PortTestContext(base: Context) : ContextWrapper(base), Closeable, ScopedRoomPreferencesContext {
    private val prefix = "port-test-${UUID.randomUUID()}:"
    override val roomPreferencePrefix get() = prefix
    private val root = File(base.cacheDir, prefix).apply { mkdirs() }
    private val names = mutableSetOf<String>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        names.add(name)
        return super.getSharedPreferences("$prefix-$name", mode)
    }
    override fun close() {
        AppPreferences.clearScopedDataForTests(this)
        names.forEach { baseContext.deleteSharedPreferences("$prefix-$it") }
        root.deleteRecursively()
    }
}

internal fun fixturePng(color: Int = 0xff5489aa.toInt(), width: Int = 160, height: Int = 400): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(color)
    return ByteArrayOutputStream().use { out ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        bitmap.recycle()
        out.toByteArray()
    }
}

internal fun fixtureArchive(entries: List<Pair<String, ByteArray>>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        entries.forEach { (name, data) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
        }
    }
    return out.toByteArray()
}

@RunWith(AndroidJUnit4::class)
class KotatsuPortIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun context() = PortTestContext(instrumentation.targetContext)
    private fun waitFor(condition: () -> Boolean) {
        val deadline = android.os.SystemClock.uptimeMillis() + 15_000
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for the reader")
    }

    @Test fun retiredShikimoriCredentialsAreClearedWithoutDroppingPublicCatalogPreferences() = context().use { ctx ->
        ctx.getSharedPreferences("fuyu_shiki_links", Context.MODE_PRIVATE).edit()
            .putString("fixture", "old-link").commit()
        ctx.getSharedPreferences("fuyu_shiki_vault", Context.MODE_PRIVATE).edit()
            .putString("fixture", "old-token").commit()
        val recommendations = ctx.roomPreferences("fuyu_recommendation_preferences")
        recommendations.edit().putString(
            "settings",
            """{"catalogs":["AniList","Shikimori","MangaUpdates"],"hidden":["shikimori:42","anilist:7"]}""",
        ).commit()

        val options = MangaRecommendationPreferences(ctx).state.value
        // The private tracker was retired, but the public recommendation catalog was restored in 0.5.0.
        assertEquals(setOf("AniList", "Shikimori", "MangaUpdates"), options.catalogs)
        val migrated = recommendations.getString("settings", "").orEmpty()
        assertTrue(migrated.contains("Shikimori"))
        assertTrue(migrated.contains("shikimori:42"))
        assertTrue(migrated.contains("anilist:7"))

        MangaRepository(ctx, networkEnabled = false)
        assertTrue(ctx.getSharedPreferences("fuyu_shiki_links", Context.MODE_PRIVATE).all.isEmpty())
        assertTrue(ctx.getSharedPreferences("fuyu_shiki_vault", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test fun selectionDomainsAndLegacyMigration() = context().use { ctx ->
        val repo = MangaRepository(ctx, networkEnabled = false)
        val a = repo.sources[0]; val b = repo.sources[1]
        ctx.roomPreferences("fuyu_sources").edit().putStringSet("pinned", setOf(a.name, b.name)).commit()
        ctx.roomPreferences("fuyu_search").edit().putStringSet("sources", setOf(a.name)).commit()
        val selection = repo.sourceSelection
        assertEquals(setOf(a.name), selection.enabled.value)
        assertEquals(setOf(b.name), selection.pending.value)
        selection.resolvePinned(false)
        selection.setEnabled(a.name, false)
        assertTrue(MangaSourceSelection(ctx, repo.sources).enabled.value.isEmpty())
        selection.setEnabled(b.name, true)
        val keyA = repo.sourceConfigKeys(a).filterIsInstance<org.koitharu.kotatsu.parsers.config.ConfigKey.Domain>().first()
        val keyB = repo.sourceConfigKeys(b).filterIsInstance<org.koitharu.kotatsu.parsers.config.ConfigKey.Domain>().first()
        val originalB = repo.sourcePreferences.value(b, keyB)
        repo.saveSourceConfig(a, listOf(keyA), mapOf(keyA.key to "https://Example.org/path"))
        assertEquals("example.org", repo.sourceDomain(a))
        assertEquals(originalB, repo.sourcePreferences.value(b, keyB))
        val recreated = MangaRepository(ctx, networkEnabled = false)
        assertEquals("example.org", recreated.sourceDomain(a))
        recreated.saveSourceConfig(a, listOf(keyA), mapOf(keyA.key to "http://bad.example"))
        assertEquals("example.org", recreated.sourceDomain(a))
        recreated.resetSourceConfig(a, listOf(keyA))
        assertNotEquals("example.org", recreated.sourceDomain(a))
        runBlocking {
            assertEquals(SourceHealth.OFFLINE, recreated.probeSource(b))
            assertTrue(runCatching { recreated.catalog(a, 0, "", null) }.exceptionOrNull() is SourceDisabled)
        }
    }

    @Test fun sourceSessionsArePartitioned() = context().use { ctx ->
        val store = SourceSessionStore(ctx)
        val url = "https://example.org/account".toHttpUrl()
        val other = "https://other.example/account".toHttpUrl()
        val cookie = requireNotNull(okhttp3.Cookie.parse(url, "session=fixture; Path=/; Secure; HttpOnly"))
        store.save("SOURCE_A", url, listOf(cookie))
        assertEquals("fixture", store.load("SOURCE_A", url).single().value)
        assertTrue(store.load("SOURCE_B", url).isEmpty())
        assertTrue(store.load("SOURCE_A", other).isEmpty())
        store.clear("SOURCE_A", "example.org")
        assertTrue(store.load("SOURCE_A", url).isEmpty())
    }

    @Test fun localArchivesDownloadsAndOfflineDisabledSource() = context().use { ctx -> runBlocking {
        val repo = MangaRepository(ctx, networkEnabled = false)
        val png = fixturePng()
        val archive = fixtureArchive(listOf("10.png" to png, "2.png" to png, "1.png" to png))
        val manga = repo.local.importStream(ByteArrayInputStream(archive), "Fixture")
        val chapter = manga.chapters!!.single()
        val pages = repo.pages(chapter)
        assertEquals(3, pages.size)
        assertTrue(repo.pageCache.load(chapter, pages[0], DownloadSlots()).file.isFile)
        val restored = repo.restore(ShelfEntry.from(manga, true, 0))!!
        assertEquals(manga.id, restored.id)
        assertEquals(3, repo.pages(restored.chapters!!.single()).size)
        for (invalid in listOf(
            byteArrayOf(1, 2, 3),
            fixtureArchive(listOf("readme.txt" to png)),
            fixtureArchive(listOf("../escape.png" to png)),
            fixtureArchive(listOf("bad.png" to byteArrayOf(1, 2, 3))),
        )) assertTrue(runCatching { repo.local.importStream(ByteArrayInputStream(invalid), "Invalid") }.isFailure)

        // A disabled remote source can still package verified pages already in the image cache.
        val source = repo.sources.first()
        val remoteChapter = MangaChapter(803L, "Chapter", 1f, 0, "/chapter", "A", 0, "main", source)
        val remote = fixtureRemote(source, remoteChapter)
        val remotePages = (1..3).map { MangaPage(it.toLong(), "/page/$it", null, source) }
        val cache = File(ctx.cacheDir, "fuyu_manga_pages").apply { mkdirs() }
        remotePages.forEach { page ->
            File(cache, mangaKey(source.name, remoteChapter.id, page.id, page.url) + ".img").writeBytes(png)
        }
        repo.sourceSelection.setEnabled(source.name, false)
        for (format in DownloadFormat.entries) {
            repo.downloads.format = format
            repo.downloads.download(remote, remoteChapter, remotePages, repo.pageCache, "fixture") { _, _ -> }
            val entry = repo.downloads.entries.value.single()
            assertEquals(format, entry.format)
            assertEquals(1, repo.downloads.verifyIndex().available)
            val offlinePages = repo.pages(remoteChapter)
            assertEquals(3, offlinePages.size)
            assertTrue(repo.pageCache.load(remoteChapter, offlinePages.last(), DownloadSlots()).file.isFile)
            repo.downloads.remove(entry.key)
            assertTrue(repo.downloads.entries.value.isEmpty())
        }
    } }

    private fun fixtureRemote(source: ParserMangaSource, chapter: MangaChapter) = Manga(
        id = 801L, title = "Remote fixture", altTitles = emptySet(), url = "/fixture",
        publicUrl = "https://example.org/fixture", rating = -1f, contentRating = null,
        coverUrl = null, largeCoverUrl = null, tags = emptySet(), state = null, authors = emptySet(),
        description = null, chapters = listOf(chapter), source = source,
    )

    @Test fun readingProgressAndBackupRestore() = context().use { ctx ->
        val repo = MangaRepository(ctx, networkEnabled = false)
        val png = fixturePng()
        val archive = fixtureArchive((1..4).map { "$it.png" to png })
        val manga = runBlocking { repo.local.importStream(ByteArrayInputStream(archive), "Local fixture") }
        val chapter = manga.chapters!!.single()
        repo.shelf.toggleFavorite(manga)
        repo.positions.save(manga.source.name, manga.id, chapter.id, 1)
        val beforeShelf = repo.shelf.entries.value
        val beforeStats = repo.readingStats.entries.value
        val beforePosition = repo.positions.get(manga.source.name, manga.id)
        val vm = MangaViewModel(repo)
        instrumentation.runOnMainSync { vm.openManga(manga) }
        waitFor { vm.state.value.stage == MangaStage.DETAILS && !vm.state.value.loading }
        instrumentation.runOnMainSync { vm.openChapter(chapter) }
        waitFor { vm.state.value.session != null }
        instrumentation.runOnMainSync {
            vm.selectPage(3); vm.completeChapter()
            vm.back()
        }
        assertEquals(MangaPosition(chapter.id, 3), repo.positions.get(manga.source.name, manga.id))
        assertNotEquals(beforeShelf, repo.shelf.entries.value)
        assertNotEquals(beforeStats, repo.readingStats.entries.value)
        val afterShelf = repo.shelf.entries.value
        val afterStats = repo.readingStats.entries.value
        val exported = repo.backup.export()
        val parsed = repo.backup.validate(exported)
        repo.positions.save(manga.source.name, manga.id, chapter.id, 0)
        repo.backup.restore(parsed)
        assertEquals(MangaPosition(chapter.id, 3), repo.positions.get(manga.source.name, manga.id))
        assertEquals(afterShelf, repo.shelf.entries.value)
        assertEquals(afterStats, repo.readingStats.entries.value)
        assertNotEquals(beforePosition, repo.positions.get(manga.source.name, manga.id))
        assertTrue(runCatching { repo.backup.validate("{\"format\":2,\"sections\":{\"unknown\":{}}}") }.isFailure)
    }
}
