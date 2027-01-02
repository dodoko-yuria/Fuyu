// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** Downloads can use a persisted Storage Access Framework tree. Each chapter owns one folder. */
internal class MangaExternalStorage(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val prefs = app.roomPreferences("fuyu_external_storage")
    private val cache = File(app.cacheDir, "fuyu_external_pages")
    val tree: String? get() = prefs.getString("tree", null)

    fun setTree(uri: Uri?) {
        if (uri != null) {
            require(DocumentsContract.isTreeUri(uri))
            resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            require(resolver.query(root, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true)
        }
        prefs.edit().putString("tree", uri?.toString()).apply()
    }

    private fun child(folder: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder))
        return resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            var alternative: Uri? = null
            while (cursor.moveToNext()) {
                val display = cursor.getString(1).orEmpty()
                val uri = DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0))
                if (display == name) return@use uri
                if (display.startsWith("$name.")) alternative = uri
            }
            alternative
        }
    }

    private fun digest(file: File): ByteArray = file.inputStream().use(::digest)
    private fun digest(input: java.io.InputStream): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
        return hash.digest()
    }

    /** The returned folder is only recorded after all files have been verified. */
    fun copyFrom(local: File, treeString: String, key: String): String {
        val tree = Uri.parse(treeString)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val folder = DocumentsContract.createDocument(resolver, root, Document.MIME_TYPE_DIR,
            "Fuyu-${key.take(16)}-${UUID.randomUUID()}") ?: throw IOException("Cannot create chapter folder")
        try {
            val files = local.listFiles()?.filter { it.isFile } ?: throw IOException("Cannot read chapter")
            require(files.any { it.name == "manifest.json" })
            for (file in files) {
                val target = DocumentsContract.createDocument(resolver, folder, if (file.extension == "cbz") "application/zip" else "application/octet-stream", file.name)
                    ?: throw IOException("Cannot create chapter file")
                val out = resolver.openOutputStream(target, "wt") ?: throw IOException("Cannot write chapter file")
                out.use { output -> file.inputStream().use { it.copyTo(output) } }
                val actual = resolver.openInputStream(target)?.use(::digest) ?: throw IOException("Cannot verify chapter file")
                check(digest(file).contentEquals(actual)) { "Chapter file verification failed" }
            }
            return folder.toString()
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, folder) }
            throw e
        }
    }

    /** A disposable local copy is required by the image decoder. */
    @Synchronized fun materialize(folder: String, name: String): File? {
        require(safeChapterFile(name))
        val target = File(cache, mangaKey(folder, name) + ".img")
        if (target.isFile && target.length() > 0) return target
        val document = child(Uri.parse(folder), name) ?: return null
        check(cache.exists() || cache.mkdirs())
        val temp = File.createTempFile("external-", ".part", cache)
        try {
            val input = resolver.openInputStream(document) ?: return null
            input.use { source -> temp.outputStream().use { output ->
                copyLimited(source, output, 100L * 1024 * 1024) { true }
            } }
            if (temp.length() == 0L || !temp.renameTo(target)) throw IOException("Cannot cache chapter file")
            return target
        } finally { temp.delete() }
    }

    /** Open the original document, bypassing the disposable image cache. */
    fun open(folder: String, name: String): java.io.InputStream? {
        require(safeChapterFile(name))
        val document = child(Uri.parse(folder), name) ?: return null
        return resolver.openInputStream(document)
    }

    fun names(folder: String): Set<String> {
        val uri = Uri.parse(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("Cannot read chapter folder")
        return cursor.use { buildSet { while (it.moveToNext()) add(it.getString(0).orEmpty()) } }
    }

    /** List only chapter directories in the selected tree. */
    fun chapterFolders(treeString: String): List<String> {
        val tree = Uri.parse(treeString)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(root))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null) ?: throw IOException("Cannot read download folder")
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    if (it.getString(1).orEmpty().startsWith("Fuyu-") && it.getString(2) == Document.MIME_TYPE_DIR)
                        add(DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)).toString())
                }
            }
        }
    }

    fun isOwnedFolder(folder: String, key: String): Boolean = runCatching {
        val uri = Uri.parse(folder)
        val cursor = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)
            ?: return@runCatching false
        cursor.use {
            if (!it.moveToFirst() || it.getString(1) != Document.MIME_TYPE_DIR) return@use false
            val name = it.getString(0).orEmpty()
            val prefix = "Fuyu-${key.take(16)}-"
            name.startsWith(prefix) && runCatching { UUID.fromString(name.removePrefix(prefix)) }.isSuccess
        }
    }.getOrDefault(false)

    fun deleteOwned(folder: String, expected: Set<String>) {
        require(names(folder) == expected)
        val root = Uri.parse(folder)
        val children = deletionOrder(expected).map { requireNotNull(child(root, it)) }
        children.forEach { check(DocumentsContract.deleteDocument(resolver, it)) }
        check(names(folder).isEmpty())
        check(DocumentsContract.deleteDocument(resolver, root))
    }

    fun delete(folder: String) {
        check(DocumentsContract.deleteDocument(resolver, Uri.parse(folder))) { "Cannot remove chapter folder" }
    }
    fun clearCache() { cache.deleteRecursively() }
    fun cacheSize(): Long = cache.listFiles().orEmpty().sumOf { it.length() }
}

private fun safeChapterFile(name: String): Boolean = name == "manifest.json" || name == "chapter.cbz" ||
    name.matches(Regex("-?[0-9]+\\.(img|jpg|png|webp|gif|avif|bmp)"))

/** Leave the ownership manifest intact until all page files have been removed. */
internal fun deletionOrder(names: Set<String>): List<String> =
    names.filterNot { it == "manifest.json" }.sorted() + names.filter { it == "manifest.json" }
