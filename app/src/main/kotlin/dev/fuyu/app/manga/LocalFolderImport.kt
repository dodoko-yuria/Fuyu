// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Enumerate a user-selected SAF tree without changing or deleting its documents. */
internal suspend fun localFolderFiles(context: Context, tree: Uri): List<Uri> = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val found = mutableListOf<Uri>()
    val seen = hashSetOf<String>()
    suspend fun visit(id: String, depth: Int) {
        currentCoroutineContext().ensureActive()
        if (depth > 8 || !seen.add(id) || found.size >= 500) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext() && found.size < 500) {
                val child = cursor.getString(0) ?: continue
                val name = cursor.getString(1).orEmpty()
                val mime = cursor.getString(2)
                if (mime == Document.MIME_TYPE_DIR) visit(child, depth + 1)
                else if (name.substringAfterLast('.', "").lowercase() in setOf("pdf", "epub", "cbz", "zip"))
                    found += DocumentsContract.buildDocumentUriUsingTree(tree, child)
            }
        }
    }
    visit(DocumentsContract.getTreeDocumentId(tree), 0)
    found
}
