package dev.sakura.app.data

import android.content.ContextWrapper
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class DocumentStorageAndroidTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val authority = "dev.sakura.app.test.documents"
    private val tree get() = DocumentsContract.buildTreeDocumentUri(authority, "root")
    private fun control(name: String) {
        DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, name))
    }
    private fun queries(): Int = context.contentResolver.query(
        DocumentsContract.buildDocumentUri(authority, "__stats__"), arrayOf("queries"), null, null, null,
    )!!.use { it.moveToFirst(); it.getInt(0) }

    @Test fun transferCachesDirectoryListingsAndRetainsVerifiedContent() {
        control("__reset__")
        val destination = TreeDownloadStorage(context, tree, cacheListings = true)
        val sourceDirectory = File(context.cacheDir, "copy-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        try {
            val source = PrivateDownloadStorage(sourceDirectory)
            val before = queries()
            repeat(40) { index ->
                val name = "Source/Book/$index.html"
                source.writeNew(name) { it.write("Chapter $index".toByteArray()) }
                copyVerified(source, destination, name) {}
            }
            assertTrue("Directory listings scaled with file count", queries() - before < 12)
            repeat(40) { index ->
                val name = "Source/Book/$index.html"
                assertEquals(source.input(name).sha256(), destination.input(name).sha256())
            }
            val reopened = TreeDownloadStorage(context, tree)
            assertEquals(40, reopened.inventory().size)
        } finally { sourceDirectory.deleteRecursively(); control("__reset__") }
    }

    @Test fun externalReplacementKeepsPriorFileWhenWritingFails() {
        control("__reset__")
        try {
            val storage = TreeDownloadStorage(context, tree)
            storage.writeNew("book.html") { it.write("Previous".toByteArray()) }
            assertThrows(java.io.IOException::class.java) {
                storage.replace("book.html") { output -> output.write("Partial".toByteArray()); throw java.io.IOException("Interrupted") }
            }
            assertEquals("Previous", storage.input("book.html").bufferedReader().use { it.readText() })
        } finally { control("__reset__") }
    }

    @Test fun interruptedPublicationRetainsRetrySourceAndPublishesOnlyAfterVerification() = runBlocking {
        control("__reset__")
        val root = File(context.cacheDir, "publication-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val isolated = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir(): File = root
        }
        try {
            val selected = DocumentFile.fromTreeUri(context, tree)!!.createFile("application/zip", "backup.zip")!!
            val archive = File(root, "complete.zip")
            ZipOutputStream(archive.outputStream()).use {
                it.putNextEntry(ZipEntry("data")); it.write("Verified".toByteArray()); it.closeEntry()
            }
            val publication = BackupPublication(isolated)
            val reservation = publication.reserve(selected.uri)
            control("__fail_write__")
            var failed = false
            try { publication.publish(reservation, archive) } catch (_: Exception) { failed = true }
            publication.release(reservation)
            assertTrue(failed)
            assertEquals(1, publication.pending().size)
            val documents = DocumentFile.fromTreeUri(context, tree)!!
            assertNull(documents.findFile("backup.zip"))
            assertNotNull(documents.findFile("backup.zip.$reservation.pending"))
            // Simulate death after a provider changed the URI but before the new URI was journaled.
            val journal = File(root, "backup_exports/$reservation.json")
            val metadata = org.json.JSONObject(journal.readText()).put("uri", selected.uri.toString())
                .put("staged", false).put("phase", "staging")
            journal.writeText(metadata.toString())
            val reopened = BackupPublication(isolated)
            reopened.retry(reservation)
            assertTrue(reopened.pending().isEmpty())
            val completed = documents.findFile("backup.zip")!!
            val written = context.contentResolver.openInputStream(completed.uri)!!.sha256()
            assertEquals(archive.inputStream().sha256(), written)
            assertNull(documents.findFile("backup.zip.$reservation.pending"))
        } finally { root.deleteRecursively(); control("__reset__") }
    }
}
