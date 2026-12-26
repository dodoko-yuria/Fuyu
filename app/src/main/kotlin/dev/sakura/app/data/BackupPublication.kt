package dev.sakura.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Publish a verified archive from a temporary document name and retain a durable retry source. */
internal class BackupPublication(private val context: Context) {
    data class Pending(val id: String, val name: String)
    private val directory = File(context.noBackupFilesDir, "backup_exports").apply { mkdirs() }
    private val resolver = context.contentResolver

    fun pending(): List<Pending> = directory.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
        runCatching {
            check(File(directory, file.nameWithoutExtension + ".zip").isFile)
            val value = JSONObject(file.readText())
            Pending(file.nameWithoutExtension, value.getString("name"))
        }.getOrNull()
    }

    suspend fun reserve(uri: Uri): String = withContext(Dispatchers.IO) {
        lock.withLock {
            val id = UUID.randomUUID().toString()
            val name = DocumentFile.fromSingleUri(context, uri)?.name ?: "sakura-backup.zip"
            val metadata = metadata(uri, name).put("stagedName", name + "." + id + ".pending")
            writeAtomic(File(directory, "$id.json"), metadata.toString())
            active.add(id)
            // A provider may reject rename. Keep the reservation so the completed archive
            // can still be saved to a compatible destination through the retry action.
            runCatching { stage(id, metadata) }
            id
        }
    }

    suspend fun publish(id: String, archive: File) = withContext(Dispatchers.IO) {
        lock.withLock {
            val source = File(directory, "$id.zip")
            val stagedSource = File(directory, "$id.zip.tmp")
            val coroutine = kotlinx.coroutines.currentCoroutineContext()
            FileOutputStream(stagedSource).use { output ->
                archive.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) { coroutine.ensureActive(); val count = input.read(buffer); if (count < 0) break; output.write(buffer, 0, count) }
                }
                output.fd.sync()
            }
            java.nio.file.Files.move(stagedSource.toPath(), source.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            finish(id, JSONObject(File(directory, "$id.json").readText()))
        }
    }

    suspend fun release(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            active.remove(id)
            if (!File(directory, "$id.zip").exists()) restoreReservation(id)
        }
    }

    suspend fun recoverReservations() = withContext(Dispatchers.IO) {
        lock.withLock {
            for (file in directory.listFiles().orEmpty().filter { it.extension == "json" }) {
                val id = file.nameWithoutExtension
                if (id !in active && !File(directory, "$id.zip").isFile) runCatching { restoreReservation(id) }
            }
        }
    }

    private fun metadata(uri: Uri, name: String): JSONObject {
        val parent = runCatching {
            val path = requireNotNull(DocumentsContract.findDocumentPath(resolver, uri)).path
            path.getOrNull(path.lastIndex - 1)?.let { id ->
                if (DocumentsContract.isTreeUri(uri)) DocumentsContract.buildDocumentUriUsingTree(uri, id)
                else DocumentsContract.buildDocumentUri(requireNotNull(uri.authority), id)
            }
        }.getOrNull()
        return JSONObject().put("uri", uri.toString()).put("name", name).put("staged", false)
            .put("verified", false).put("phase", "reserved").put("parent", parent?.toString() ?: JSONObject.NULL)
    }
    private fun save(id: String, metadata: JSONObject) = writeAtomic(File(directory, "$id.json"), metadata.toString())
    private fun named(metadata: JSONObject, name: String): Uri? {
        val direct = Uri.parse(metadata.getString("uri"))
        if (runCatching { DocumentFile.fromSingleUri(context, direct)?.let { it.exists() && it.name == name } }.getOrDefault(false) == true) return direct
        if (metadata.isNull("parent")) return null
        val parent = Uri.parse(metadata.getString("parent"))
        return runCatching {
            val id = DocumentsContract.getDocumentId(parent)
            val children = if (DocumentsContract.isTreeUri(parent)) DocumentsContract.buildChildDocumentsUriUsingTree(parent, id)
                else DocumentsContract.buildChildDocumentsUri(requireNotNull(parent.authority), id)
            val matches = mutableListOf<Uri>()
            resolver.query(children, arrayOf("document_id", "_display_name"), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) if (cursor.getString(1) == name) {
                    val child = cursor.getString(0)
                    matches += if (DocumentsContract.isTreeUri(parent)) DocumentsContract.buildDocumentUriUsingTree(parent, child)
                        else DocumentsContract.buildDocumentUri(requireNotNull(parent.authority), child)
                }
            }
            matches.singleOrNull()
        }.getOrNull()
    }
    private fun restoreReservation(id: String) {
        val file = File(directory, "$id.json")
        if (!file.isFile) return
        val metadata = JSONObject(file.readText())
        val staged = named(metadata, metadata.optString("stagedName", metadata.getString("name") + ".pending"))
        if (staged != null) {
            metadata.put("phase", "restoring"); save(id, metadata)
            val restored = DocumentsContract.renameDocument(resolver, staged, metadata.getString("name"))
                ?: throw IOException("Cannot restore backup document name")
            metadata.put("uri", restored.toString()).put("staged", false); save(id, metadata)
        } else if (named(metadata, metadata.getString("name")) == null) throw IOException("Cannot locate backup reservation")
        check(file.delete())
        File(directory, "$id.zip.tmp").delete()
    }

    private fun stage(id: String, metadata: JSONObject): Uri {
        val name = metadata.optString("stagedName", metadata.getString("name") + ".pending")
        named(metadata, name)?.let { staged ->
            metadata.put("uri", staged.toString()).put("staged", true).put("phase", "staged"); save(id, metadata)
            return staged
        }
        var uri = named(metadata, metadata.getString("name")) ?: throw IOException("Cannot locate backup document")
        runCatching { resolver.takePersistableUriPermission(uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        metadata.put("phase", "staging"); save(id, metadata)
        uri = DocumentsContract.renameDocument(resolver, uri, name) ?: throw IOException("The document provider cannot stage a backup")
        metadata.put("uri", uri.toString()).put("staged", true).put("phase", "staged"); save(id, metadata)
        return uri
    }

    suspend fun retry(id: String, newUri: Uri? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            require(id.matches(Regex("[a-f0-9-]{36}")))
            val file = File(directory, "$id.json")
            val metadata = JSONObject(file.readText())
            if (newUri != null) {
                val replacement = metadata(newUri, DocumentFile.fromSingleUri(context, newUri)?.name ?: metadata.getString("name"))
                replacement.put("stagedName", replacement.getString("name") + "." + id + ".pending")
                for (key in metadata.keys().asSequence().toList()) metadata.remove(key)
                replacement.keys().forEach { key -> metadata.put(key, replacement.get(key)) }
                writeAtomic(file, metadata.toString())
            }
            finish(id, metadata)
        }
    }

    private suspend fun finish(id: String, metadata: JSONObject) {
        val source = File(directory, "$id.zip")
        check(source.isFile) { "Pending backup is unavailable" }
        val hash = metadata.optString("sha256").ifBlank { source.inputStream().sha256().also { metadata.put("sha256", it); save(id, metadata) } }
        if (metadata.optString("phase") in setOf("publishing", "published")) {
            val completed = named(metadata, metadata.getString("name"))
            if (completed != null && runCatching { resolver.openInputStream(completed)?.sha256() == hash }.getOrDefault(false)) {
                check(File(directory, "$id.json").delete()); source.delete(); return
            }
        }
        val uri = stage(id, metadata)
        runCatching {
            resolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        if (metadata.optBoolean("verified") && runCatching { resolver.openInputStream(uri)?.sha256() == hash }.getOrDefault(false) != true) {
            metadata.put("verified", false); save(id, metadata)
        }
        if (!metadata.optBoolean("verified")) {
            val coroutine = kotlinx.coroutines.currentCoroutineContext()
            coroutine.ensureActive()
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write backup")).use { output ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutine.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            coroutine.ensureActive()
            val written = (resolver.openInputStream(uri) ?: throw IOException("Cannot verify backup")).sha256()
            check(written == hash) { "Backup verification failed" }
            metadata.put("verified", true)
            writeAtomic(File(directory, "$id.json"), metadata.toString())
        }
        metadata.put("phase", "publishing"); save(id, metadata)
        val published = DocumentsContract.renameDocument(resolver, uri, metadata.getString("name"))
            ?: throw IOException("Cannot publish backup")
        metadata.put("uri", published.toString()).put("phase", "published")
        DocumentFile.fromSingleUri(context, published)?.name?.let { metadata.put("name", it) }
        save(id, metadata)
        check(File(directory, "$id.json").delete())
        source.delete()
    }

    private companion object {
        val lock = Mutex()
        val active = hashSetOf<String>()
    }
}
