// SPDX-License-Identifier: GPL-3.0-only
// Page export and sharing adapted from Kotatsu-Redo PageSaveHelper and ShareHelper.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class ReaderPageSelection(val indices: Set<Int> = emptySet()) {
    fun toggle(index: Int) = copy(indices = if (index in indices) indices - index else indices + index)
    fun all(count: Int) = copy(indices = (0 until count.coerceAtLeast(0)).toSet())
    fun ordered(count: Int) = indices.filter { it in 0 until count }.sorted()
}

internal data class ExportedPages(val succeeded: Set<Int>, val failed: Set<Int>)

/** Retries use only failed indices. Successfully exported pages are never copied again. */
internal fun remainingExports(requested: Collection<Int>, succeeded: Set<Int>) =
    requested.distinct().sorted().filterNot { it in succeeded }

internal fun requireExportTreeAccess(read: Boolean, write: Boolean) {
    if (!read || !write) throw SecurityException("Page export folder access lost")
}

internal fun uniquePageName(base: String, extension: String, existing: Set<String>): String {
    val safe = base.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").trim(' ', '.').take(120).ifBlank { "Fuyu" }
    var n = 0
    var name = "$safe.$extension"
    while (name in existing) { n++; name = "$safe ($n).$extension" }
    return name
}

internal data class ReaderImageType(val mime: String, val extension: String)
internal fun readerImageType(file: File): ReaderImageType {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return when (bounds.outMimeType?.lowercase()) {
        "image/jpeg" -> ReaderImageType("image/jpeg", "jpg")
        "image/png" -> ReaderImageType("image/png", "png")
        "image/webp" -> ReaderImageType("image/webp", "webp")
        "image/gif" -> ReaderImageType("image/gif", "gif")
        "image/avif" -> ReaderImageType("image/avif", "avif")
        "image/bmp" -> ReaderImageType("image/bmp", "bmp")
        else -> throw IOException("Unknown image format")
    }
}

internal class ReaderImageExports(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val prefs = app.roomPreferences("fuyu_page_exports")

    val tree: String? get() = prefs.getString("tree", null)

    fun setTree(uri: Uri?) {
        if (uri != null) {
            require(DocumentsContract.isTreeUri(uri))
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            require(resolver.query(root, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true)
        }
        check(prefs.edit().putString("tree", uri?.toString()).commit())
    }

    private fun treeRoot(raw: String): Uri {
        val uri = Uri.parse(raw)
        val permission = resolver.persistedUriPermissions.find { it.uri == uri }
        requireExportTreeAccess(permission?.isReadPermission == true, permission?.isWritePermission == true)
        return DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    }

    private fun names(root: Uri): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getDocumentId(root))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("Cannot read export folder")
        return cursor.use { buildSet { while (it.moveToNext()) add(it.getString(0).orEmpty()) } }
    }

    private suspend fun save(file: File, base: String): Uri {
        val type = readerImageType(file)
        val selected = tree
        val root = selected?.let(::treeRoot)
        val name = uniquePageName(base, type.extension, root?.let(::names).orEmpty())
        val uri = if (root != null) {
            DocumentsContract.createDocument(resolver, root, type.mime, name)
        } else {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, type.mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Fuyu")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } ?: throw IOException("Cannot create image")
        try {
            val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Cannot write image")
            val job = currentCoroutineContext()[Job]
            output.use { target -> file.inputStream().use { copyLimited(it, target, Long.MAX_VALUE) { job?.isActive != false } } }
            currentCoroutineContext().ensureActive()
            if (root == null && Build.VERSION.SDK_INT >= 29) {
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                if (resolver.update(uri, ready, null, null) != 1) throw IOException("Cannot publish image")
            }
            return uri
        } catch (e: Exception) {
            runCatching { if (root != null) DocumentsContract.deleteDocument(resolver, uri) else resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** Sequential writes preserve page order and limit concurrent network and storage operations. */
    suspend fun export(session: MangaReaderSession, chapterId: Long, indices: Collection<Int>,
        onResult: (Int, Boolean) -> Unit): ExportedPages = withContext(Dispatchers.IO) {
        val ok = mutableSetOf<Int>()
        val failed = mutableSetOf<Int>()
        for (index in indices.distinct().sorted()) {
            currentCoroutineContext().ensureActive()
            try {
                val global = session.pageIndex(chapterId, index) ?: throw IOException("Page unavailable")
                val image = session.load(global).file
                save(image, "Fuyu_${(index + 1).toString().padStart(4, '0')}")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                failed.add(index)
                withContext(Dispatchers.Main) { onResult(index, false) }
                continue
            }
            ok.add(index)
            // Report a published file even if cancellation arrives immediately after the write.
            withContext(NonCancellable + Dispatchers.Main) { onResult(index, true) }
        }
        ExportedPages(ok, failed)
    }

    /** Share copies live in a dedicated cache directory until a later share cleans up old copies. */
    suspend fun shareIntent(session: MangaReaderSession, chapterId: Long, indices: Collection<Int>): Intent =
        withContext(Dispatchers.IO) {
            require(indices.isNotEmpty())
            val dir = File(app.cacheDir, "shared_images")
            check(dir.exists() || dir.mkdirs())
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            dir.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
            val files = mutableListOf<File>()
            try {
                val uris = indices.distinct().sorted().map { index ->
                    currentCoroutineContext().ensureActive()
                    val global = session.pageIndex(chapterId, index) ?: throw IOException("Page unavailable")
                    val image = session.load(global).file
                    val type = readerImageType(image)
                    val target = File(dir, "Fuyu_${index + 1}_${UUID.randomUUID()}.${type.extension}")
                    files.add(target)
                    val job = currentCoroutineContext()[Job]
                    target.outputStream().use { out ->
                        image.inputStream().use { copyLimited(it, out, Long.MAX_VALUE) { job?.isActive != false } }
                    }
                    FileProvider.getUriForFile(app, "${app.packageName}.shared", target) to type.mime
                }
                val mime = uris.map { it.second }.distinct().singleOrNull() ?: "image/*"
                val streams = ArrayList(uris.map { it.first })
                val send = if (streams.size == 1) Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, streams.first())
                } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = mime
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams)
                }
                send.clipData = android.content.ClipData.newUri(resolver, "Fuyu", streams.first()).also { clip ->
                    streams.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
                }
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send
            } catch (e: Exception) { files.forEach { it.delete() }; throw e }
        }
}
