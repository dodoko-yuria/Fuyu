// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import java.io.File
import java.security.MessageDigest
import java.util.Properties

/** Complete pages are keyed independently so a changed or reordered page list can reuse the rest. */
internal class DownloadPartial(private val directory: File, private val identity: String) {
    private val manifest = File(directory, "partial.properties")
    private var data = Properties()
    init {
        val previous = runCatching { Properties().apply { manifest.inputStream().use(::load) } }.getOrNull()
        if (directory.exists() && previous?.getProperty("identity") != identity) {
            check(directory.deleteRecursively()) { "Cannot replace partial download" }
        } else if (previous != null) data = previous
        check(directory.exists() || directory.mkdirs()) { "Cannot create partial download" }
        data.setProperty("identity", identity)
    }

    fun verified(pageKey: String): File? {
        require(pageKey.matches(Regex("[a-f0-9]{64}")))
        val name = data.getProperty("$pageKey.file") ?: return null
        if (!name.matches(Regex("[a-f0-9]{64}\\.(jpg|png|webp|gif|avif|bmp)"))) return null
        val file = File(directory, name)
        return file.takeIf { it.isFile && it.length() == data.getProperty("$pageKey.size")?.toLongOrNull() &&
            runCatching { sha256File(it) == data.getProperty("$pageKey.sha256") }.getOrDefault(false) }
    }

    fun add(pageKey: String, source: File, extension: String): File {
        require(pageKey.matches(Regex("[a-f0-9]{64}")))
        require(extension in setOf("jpg", "png", "webp", "gif", "avif", "bmp"))
        val name = "$pageKey.$extension"
        val target = File(directory, name)
        val temp = File.createTempFile("page-", ".part", directory)
        try {
            source.copyTo(temp, overwrite = true)
            check(temp.length() > 0)
            if (target.exists()) check(target.delete())
            check(temp.renameTo(target))
            data.setProperty("$pageKey.file", name)
            data.setProperty("$pageKey.size", target.length().toString())
            data.setProperty("$pageKey.sha256", sha256File(target))
            val next = File(directory, "partial.tmp")
            next.outputStream().use { data.store(it, null) }
            check(next.renameTo(manifest)) { "Cannot save partial download" }
            return target
        } finally { temp.delete() }
    }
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

internal fun downloadPageIdentity(id: Long, url: String): String = mangaKey(id, url)

internal fun downloadIdentity(source: String, mangaId: Long, chapterId: Long, chapterUrl: String,
    format: DownloadFormat, session: String, pages: List<Pair<Long, String>>): String =
    mangaKey(source, mangaId, chapterId, chapterUrl, format.name, session,
        pages.joinToString("") { downloadPageIdentity(it.first, it.second) })

internal fun resumeAfterQueuePause(status: String): Boolean = status != "paused"
