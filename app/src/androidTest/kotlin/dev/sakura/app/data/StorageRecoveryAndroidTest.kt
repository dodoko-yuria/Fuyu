package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File

@RunWith(AndroidJUnit4::class)
class StorageRecoveryAndroidTest {
    @Test fun reconstructsBothLostRegistriesFromChapterMetadata() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "storage-recovery-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val preferences = "storage-recovery-" + java.util.UUID.randomUUID()
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(preferences + name, mode)
        }
        try {
            val folder = File(root, "Sakura/downloads/novels/Source/Book").apply { mkdirs() }
            val key = "source|novel|chapter"
            val encoded = android.util.Base64.encodeToString(key.toByteArray(), android.util.Base64.NO_WRAP)
            File(folder, "001 - Saved.html").writeText("<!--sakura-key:$encoded-->\n<p>Saved</p>")
            val translation = File(folder, "_translated").apply { mkdirs() }
            File(translation, "002 - Translated.chapter.json").writeText(JSONObject().put("key", "source|novel|translated").toString())
            val repo = GlobalContext.get().get<PluginRepository>()
            val layout = NovelDownloadStorage(context, repo, NovelCache(context), LibraryRepository(context))
            assertEquals(3, layout.recoverRegistries(force = true))
            assertEquals("Source/Book", layout.path(key))
            assertEquals("001 - Saved", layout.chapterStem(key))
            assertEquals(2, layout.registeredChapterKeys().size)
            val reopened = NovelDownloadStorage(context, repo, NovelCache(context), LibraryRepository(context))
            assertEquals(layout.registeredChapterKeys(), reopened.registeredChapterKeys())
        } finally {
            base.deleteSharedPreferences(preferences + "sakura_download_storage")
            root.deleteRecursively()
        }
    }

    @Test fun branchOwnershipSurvivesCacheDeletionAndSourceReordering() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "chapter-identity-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : ContextWrapper(base) { override fun getFilesDir(): File = root }
        try {
            fun chapter(branch: String) = dev.sakura.plugin.ChapterItem("Chapter", "/same", null, 1.0, branch)
            val novel = dev.sakura.plugin.NovelDetails("Book", "novel", null, null, null, null, emptyList(),
                dev.sakura.plugin.NovelStatus.Unknown, null, listOf(chapter("A"), chapter("B")))
            val first = ChapterIdentityStore(context).identify("identity-test", "novel", novel, null)
            NovelCache(context).clearPages()
            val reordered = novel.copy(chapters = novel.chapters.reversed())
            val second = ChapterIdentityStore(context).identify("identity-test", "novel", reordered, null)
            assertEquals(first.chapters.associate { it.scanlator to it.path }, second.chapters.associate { it.scanlator to it.path })
            assertEquals("/same", second.chapters.first { it.scanlator == "A" }.path)
        } finally { root.deleteRecursively() }
    }

    @Test fun streamsBinaryImagesDeclaredAfterTheirChapterReferences() {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "fb2-image-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        var html = ""
        try {
            val xml = """<FictionBook xmlns:l="http://www.w3.org/1999/xlink">
                <description><title-info><book-title>Book</book-title><coverpage><image l:href="#pic"/></coverpage></title-info></description>
                <body><section><p>Text</p><image l:href="#pic"/></section></body>
                <binary id="pic" content-type="image/png">YWJj</binary></FictionBook>"""
            val metadata = Fb2Reader.read(xml.byteInputStream(), root,
                { id, data -> assertEquals("pic", id); assertArrayEquals("abc".toByteArray(), data); "img-1.png" },
                { "https://local.invalid/$it" }, { _, value -> html += value })
            assertEquals("img-1.png", metadata.cover)
            assertTrue(html.contains("https://local.invalid/img-1.png"))
        } finally { root.deleteRecursively() }
    }
}
