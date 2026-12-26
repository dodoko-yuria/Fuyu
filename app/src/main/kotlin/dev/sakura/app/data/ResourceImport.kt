package dev.sakura.app.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Publish only a bounded, validated resource; cancellation also removes an unclaimed result. */
internal suspend fun importResource(
    context: Context, uri: Uri, directory: String, maxBytes: Long, suffix: String = "",
    validate: (File) -> Boolean,
): File {
    var published: File? = null
    try {
        return withContext(Dispatchers.IO) {
            val root = File(context.filesDir, directory).canonicalFile
            check(root.isDirectory || root.mkdirs())
            val staging = File.createTempFile("resource-", ".tmp", root)
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open resource")
                input.use { source -> staging.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > maxBytes) throw IOException("Resource exceeds the size limit")
                        out.write(buffer, 0, read)
                    }
                    out.fd.sync()
                } }
                if (!validate(staging)) throw IOException("Invalid resource content")
                ensureActive()
                val result = File(root, UUID.randomUUID().toString() + suffix)
                Files.move(staging.toPath(), result.toPath(), StandardCopyOption.ATOMIC_MOVE)
                published = result
                result
            } finally { staging.delete() }
        }
    } catch (error: Throwable) {
        published?.delete()
        throw error
    }
}
