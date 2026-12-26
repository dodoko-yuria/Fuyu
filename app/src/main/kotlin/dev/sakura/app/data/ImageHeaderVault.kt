package dev.sakura.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Private image request headers never share the backup domain of library/history metadata. */
internal class ImageHeaderVault(context: Context, component: String) {
    private val directory = File(context.noBackupFilesDir, "image_headers").apply { check(isDirectory || mkdirs()) }
    private val snapshot = RepositorySnapshot(File(directory, "$component.headers.json"))
    private val monitor = Any()
    private var saved = snapshot.read<Map<String, Map<String, String>>>(emptyMap()) { text ->
        val root = JSONObject(text)
        require(root.getInt("v") == 1)
        val entries = root.getJSONObject("entries")
        entries.keys().asSequence().associateWith { key ->
            val headers = entries.getJSONObject(key)
            headers.keys().asSequence().associateWith { headers.getString(it) }
        }
    }

    fun restore(key: String, headers: Map<String, String>): Map<String, String> = synchronized(monitor) {
        // Legacy headers remain readable until a complete durable vault has been written.
        publicHeaders(headers) + saved[key].orEmpty() + headers.filterKeys { !public(it) }
    }

    /** Stage additions first; retired credentials remain available until metadata commits. */
    fun save(entries: Map<String, Map<String, String>>) = synchronized(monitor) {
        persist(saved + privateHeaders(entries))
    }

    fun metadataCommitted(entries: Map<String, Map<String, String>>) = synchronized(monitor) {
        persist(privateHeaders(entries))
    }

    private fun privateHeaders(entries: Map<String, Map<String, String>>) =
        entries.mapValues { (_, headers) -> headers.filterKeys { !public(it) } }.filterValues { it.isNotEmpty() }

    private fun persist(headers: Map<String, Map<String, String>>) {
        if (headers != saved) {
            val root = JSONObject().put("v", 1).put("entries", JSONObject().also { data ->
                headers.forEach { (key, values) -> data.put(key, JSONObject(values)) }
            })
            snapshot.write(root.toString())
            saved = headers
        }
    }

    companion object {
        private fun public(name: String) = name.equals("Accept", true) || name.equals("Accept-Language", true) || name.equals("User-Agent", true)
        fun publicHeaders(headers: Map<String, String>): Map<String, String> = headers.filterKeys(::public)

        /** Called before the platform starts streaming any files, including when repositories are lazy. */
        fun prepareSystemBackup(context: Context) = RepositorySnapshot.snapshotFiles {
            for ((component, headerField) in listOf("library" to "headers", "history" to "h")) {
                val file = File(context.filesDir, "$component.json")
                if (!file.isFile && !File(file.path + ".bak").isFile) continue
                val root = BackupValidation.json(file.name, android.util.AtomicFile(file).readFully().toString(Charsets.UTF_8))
                val records = if (root is JSONArray) root else (root as JSONObject).optJSONArray("items") ?: JSONArray()
                val vault = ImageHeaderVault(context, component)
                val private = linkedMapOf<String, Map<String, String>>()
                var changed = false
                for (i in 0 until records.length()) {
                    val record = records.getJSONObject(i)
                    val id = record.getString(if (component == "library") "pluginId" else "pid")
                    val key = libraryKey(id, record.getString("path"))
                    val raw = record.optJSONObject(headerField) ?: JSONObject()
                    val headers = raw.keys().asSequence().associateWith { raw.getString(it) }
                    private[key] = vault.restore(key, headers)
                    val safe = publicHeaders(headers)
                    if (safe.size != headers.size) { record.put(headerField, JSONObject(safe)); changed = true }
                }
                vault.save(private)
                if (changed) writeAtomic(file, root.toString())
                vault.metadataCommitted(private)
            }
        }
    }
}
