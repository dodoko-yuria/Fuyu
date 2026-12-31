// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/** Only complete, verified files in our private staging directory can be reused. */
internal class DownloadPartial(private val directory: File, private val identity: String) {
    private val manifest = File(directory, "partial.json")
    private var data = JSONObject()
    init {
        if (directory.exists()) {
            val previous = runCatching { JSONObject(manifest.readText()) }.getOrNull()
            if (previous?.optString("identity") == identity) data = previous
            else {
                // A different source/session/page list must never reuse these files.
                check(directory.deleteRecursively()) { "Cannot replace partial download" }
            }
        }
        check(directory.exists() || directory.mkdirs()) { "Cannot create partial download" }
        if (!data.has("identity")) data = JSONObject().put("identity", identity).put("pages", JSONObject())
    }
    fun verified(index: Int): File? {
        val record = data.getJSONObject("pages").optJSONObject(index.toString()) ?: return null
        val name = record.optString("file")
        if (!name.matches(Regex("[0-9]{5,}\\.(jpg|png|webp|gif|avif|bmp)"))) return null
        val file = File(directory, name)
        return file.takeIf { it.isFile && it.length() == record.optLong("length") &&
            runCatching { sha256File(it) == record.optString("sha256") }.getOrDefault(false) }
    }
    fun add(index: Int, source: File, extension: String): File {
        require(extension in setOf("jpg", "png", "webp", "gif", "avif", "bmp"))
        val name = "%05d.%s".format(java.util.Locale.ROOT, index + 1, extension)
        val target = File(directory, name)
        val temp = File.createTempFile("page-", ".part", directory)
        try {
            source.copyTo(temp, overwrite = true)
            check(temp.length() > 0)
            if (target.exists()) check(target.delete())
            check(temp.renameTo(target))
            data.getJSONObject("pages").put(index.toString(), JSONObject().put("file", name)
                .put("length", target.length()).put("sha256", sha256File(target)))
            val next = File(directory, "partial.tmp")
            next.writeText(data.toString())
            // The previous manifest is recoverable only after the new page is complete.
            check(next.renameTo(manifest)) { "Cannot save partial download" }
            return target
        } finally { temp.delete() }
    }
    fun removeMetadata() { manifest.delete(); File(directory, "partial.tmp").delete() }
}

internal fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            digest.update(buffer, 0, size)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun downloadIdentity(source: String, mangaId: Long, chapterId: Long, chapterUrl: String,
    format: DownloadFormat, session: String, pages: List<Pair<Long, String>>): String =
    mangaKey(source, mangaId, chapterId, chapterUrl, format.name, session,
        pages.joinToString("") { mangaKey(it.first, it.second) })

internal fun resumeAfterQueuePause(status: String): Boolean = status != "paused"
