package dev.sakura.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecoveryAndroidTest {
    @Test fun appliesRecoveredLibraryWhileLiveFileIsStillDamaged() = kotlinx.coroutines.runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "recovery-restore-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : android.content.ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
        }
        val damaged = """{"items":[{"pluginId":"p","path":"one","name":"Saved"},{"pluginId":"unfinished"""
        try {
            val library = File(root, "library.json").apply { writeText(damaged) }
            val manager = BackupManager(context)
            val preview = manager.prepareRecovery("library.json")
            manager.scheduleRestore(preview, setOf(BackupGroup.Library))
            manager.applyPending()
            assertEquals(true, manager.consumeResult())
            assertEquals("Saved", JSONObject(library.readText()).getJSONArray("items").getJSONObject(0).getString("name"))
            assertTrue(File(root, "corrupt_snapshots").listFiles().orEmpty().any { it.readText() == damaged })
        } finally { root.deleteRecursively() }
    }

    @Test fun recoversOnlyCompleteRecordsAndMergesNewerLiveValues() {
        val damaged = """{"items":[{"pluginId":"p","path":"one","name":"Old"},{"pluginId":"p","path":"two","name":"Saved"},{"pluginId":"truncated"""
        val recovered = JsonRecovery.recover("library.json", damaged) as JSONObject
        assertEquals(2, recovered.getJSONArray("items").length())
        val current = JSONObject("""{"items":[{"pluginId":"p","path":"one","name":"New"}]}""")
        val merged = JsonRecovery.merge(recovered, current) as JSONObject
        val items = merged.getJSONArray("items")
        assertEquals(2, items.length())
        assertEquals("New", items.getJSONObject(0).getString("name"))
        assertEquals("two", items.getJSONObject(1).getString("path"))
    }

    @Test fun preservesDamagedBytesBeforePublishingAReplacement() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val directory = File(base, "recovery-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val file = File(directory, "history.json")
        try {
            val damaged = """[{"pid":"broken"""
            file.writeText(damaged)
            val snapshot = RepositorySnapshot(file)
            assertEquals("empty", snapshot.read("empty") { "unexpected" })
            snapshot.write("[]")
            assertEquals("[]", file.readText())
            assertEquals(damaged, File(directory, "corrupt_snapshots").listFiles()!!.single().readText())
        } finally { directory.deleteRecursively() }
    }

    @Test fun rejectsLocalBooksWithMissingChapterFiles() = kotlinx.coroutines.runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val root = File(base, "backup-validation-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        try {
            val book = File(root, "files/local_novels/00000000-0000-0000-0000-000000000001").apply { mkdirs() }
            File(book, "novel.json").writeText("""{"title":"Book","chapters":["One"]}""")
            var rejected = false
            try { BackupContents.validate(root, null) } catch (_: IllegalArgumentException) { rejected = true }
            assertTrue(rejected)
            File(book, "chapter-1.html").writeText("<p>Text</p>")
            BackupContents.validate(root, null)
        } finally { root.deleteRecursively() }
    }
}
