package dev.sakura.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Local regression checks: no QuickJS, source requests or paid translation APIs. */
@RunWith(AndroidJUnit4::class)
class StabilizationAndroidTest {
    @Test fun systemBackupPreparationPreservesAuthOutsideExportedMetadata() = kotlinx.coroutines.runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "header-vault-221-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : android.content.ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        try {
            val library = File(root, "library.json").apply {
                writeText("""{"items":[{"pluginId":"p","path":"book","name":"Book","headers":{"Authorization":"Bearer fixture-only","Cookie":"fixture=value","Accept":"image/*"}}],"read":{"p|book":["one"]}}""")
            }
            val history = File(root, "history.json").apply {
                writeText("""[{"pid":"p","path":"book","name":"Book","h":{"Authorization":"Bearer history-fixture","Referer":"https://example.test/private"}}]""")
            }
            ImageHeaderVault.prepareSystemBackup(context)
            ImageHeaderVault.prepareSystemBackup(context)
            val persisted = JSONObject(library.readText())
            val headers = persisted.getJSONArray("items").getJSONObject(0).getJSONObject("headers")
            assertFalse(headers.has("Authorization"))
            assertFalse(headers.has("Cookie"))
            assertEquals("image/*", headers.getString("Accept"))
            assertEquals("one", persisted.getJSONObject("read").getJSONArray("p|book").getString(0))
            assertFalse(history.readText().contains("history-fixture"))
            val historyRepository = HistoryRepository(context)
            assertEquals("Bearer history-fixture", historyRepository.state.value.single().imageHeaders["Authorization"])
            assertEquals("https://example.test/private", historyRepository.state.value.single().imageHeaders["Referer"])
            val repository = LibraryRepository(context)
            val item = repository.state.value.items.single()
            assertEquals("Bearer fixture-only", item.imageHeaders["Authorization"])
            assertEquals("fixture=value", item.imageHeaders["Cookie"])
            repository.updateMeta("p", "book", null, 2)
            repository.flush()
            assertFalse(library.readText().contains("fixture-only"))
            assertTrue(File(context.noBackupFilesDir, "image_headers/library.headers.json").isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun retiredHeadersRemainUntilMetadataCommits() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "header-stage-221-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : android.content.ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = root
        }
        try {
            val vault = ImageHeaderVault(context, "library")
            val headers = mapOf("p|book" to mapOf("Authorization" to "fixture-only"))
            vault.save(headers)
            vault.metadataCommitted(headers)
            vault.save(emptyMap())
            assertEquals("fixture-only", ImageHeaderVault(context, "library").restore("p|book", emptyMap())["Authorization"])
            vault.metadataCommitted(emptyMap())
            assertTrue(ImageHeaderVault(context, "library").restore("p|book", emptyMap()).isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun ownBackupSkipsInterruptedImportAndRemainsRestorable() = kotlinx.coroutines.runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "backup-221-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : android.content.ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("dev.sakura.app.test.documents", "root")
        val target = androidx.documentfile.provider.DocumentFile.fromTreeUri(base, tree)!!
            .createFile("application/zip", "backup-" + java.util.UUID.randomUUID() + ".zip")!!
        try {
            val book = File(root, "local_novels/00000000-0000-0000-0000-000000000001").apply { mkdirs() }
            File(book, "novel.json").writeText("""{"title":"Book","chapters":["One"],"originalRetained":false}""")
            File(book, "chapter-1.html").writeText("<p>Text</p>")
            File(root, "local_novels/.unfinished/_import").apply { mkdirs() }
            File(root, "local_novels/.unfinished/_import/partial").writeText("unfinished")
            val manager = BackupManager(context)
            assertEquals(2, manager.export(target.uri, setOf(BackupGroup.Library)))
            val prepared = manager.prepare(target.uri)
            assertTrue(BackupGroup.Library in prepared.preview.counts)
            assertFalse(File(prepared.directory, "files/local_novels/.unfinished").exists())
            assertEquals("<p>Text</p>", File(prepared.directory, "files/local_novels/${book.name}/chapter-1.html").readText())
            val cleanup = manager.discard(prepared)
            assertNull(manager.discard(prepared))
            cleanup?.join()
            Unit
        } finally { target.delete(); root.deleteRecursively() }
    }

    @Test fun changingReaderStyleReusesContentAndDocumentIdentity() {
        val html = "<p>Text</p><img src='https://example.test/image.png'>"
        val state = dev.sakura.app.ui.reader.ReaderState(rawHtml = html, baseUrl = "https://example.test/",
            blocks = dev.sakura.app.ui.reader.HtmlBlocks.parse(html, "https://example.test/"))
        val content = dev.sakura.app.ui.reader.prepareWebContent(state)
        val textStyle = dev.sakura.app.ui.reader.ReaderTextStyle(1.55f, 12f, "source", false, false, false, false)
        fun document(size: Float, color: androidx.compose.ui.graphics.Color, paged: Boolean = false) =
            dev.sakura.app.ui.reader.buildWebDocument(state, size, ReaderPrefs.FONT_SERIF, 16f, 24f, textStyle,
                color, androidx.compose.ui.graphics.Color.Black, paged = paged, prepared = content)
        val first = document(18f, androidx.compose.ui.graphics.Color.White)
        val changed = document(24f, androidx.compose.ui.graphics.Color.Yellow)
        assertEquals(first.shell, changed.shell)
        assertEquals(first.images, changed.images)
        assertEquals(first.blocks, changed.blocks)
        assertNotEquals(first.style, changed.style)
        assertNotEquals(first.html, changed.html)
        assertNotEquals(first.shell, document(18f, androidx.compose.ui.graphics.Color.White, true).shell)
    }

    @Test fun recoveryKeepsCoordinatesAndTimestampTogether() {
        val old = JSONObject("""{"same":[3,9,100],"old":[2,2,90]}""")
        val current = JSONObject("""{"same":[5,5,200],"new":[1,1,300]}""")
        val merged = JsonRecovery.mergeFor("positions.json", old, current) as JSONObject
        assertEquals("[5,5,200]", merged.getJSONArray("same").toString())
        assertEquals("[2,2,90]", merged.getJSONArray("old").toString())
        assertEquals("[1,1,300]", merged.getJSONArray("new").toString())
        BackupValidation.json("positions.json", merged.toString())
    }

    @Test fun rejectsMalformedTranslationOptionsWithoutDiscardingUnrelatedLiveFields() {
        for (invalid in listOf("""{"temperature":"NaN"}""", """{"topP":"Infinity"}""",
            """{"temperature":3}""", """{"topK":1.5}""", """{"retryCount":-1}""",
            """{"models":{"gemini":42}}""", """{"cache":"true"}""")) {
            assertTrue(runCatching { TranslationOptionsValidation.check(JSONObject(invalid)) }.isFailure)
        }
        val live = TranslationOptionsValidation.readable(JSONObject("""{"temperature":"NaN","customModifier":"Keep this prompt","target":"ja"}"""))
        assertFalse(live.has("temperature"))
        assertEquals("Keep this prompt", live.getString("customModifier"))
        assertEquals("ja", live.getString("target"))
        TranslationOptionsValidation.check(JSONObject("""{"temperature":0.62,"topP":0.9,"topK":36,"customPromptIndependent":true}"""))
    }

    @Test fun resourceReferencesCannotEscapeOwnedDirectories() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertNull(OwnedResources.file(context, "covers", File(context.filesDir, "library.json").path))
        assertNull(OwnedResources.file(context, "fonts", "fonts/../history.json"))
        assertFalse(OwnedResources.validBackupReference("/data/user/0/dev.sakura.app/files/library.json", "covers"))
        assertFalse(OwnedResources.validBackupReference("covers/../library.json", "covers"))
        assertTrue(OwnedResources.validBackupReference("/data/user/10/dev.sakura.app/files/covers/image", "covers"))
        assertTrue(OwnedResources.validBackupReference("fonts/custom.ttf", "fonts"))
    }
}
