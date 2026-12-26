package dev.sakura.app.data

import android.content.Context
import java.io.File

/** A resource reference never grants permission to access another application file. */
internal object OwnedResources {
    fun file(context: Context, directory: String, reference: String): File? = runCatching {
        require(directory in setOf("covers", "fonts"))
        val root = File(context.filesDir, directory).canonicalFile
        val input = File(reference)
        val target = (if (input.isAbsolute) input else File(context.filesDir, reference)).canonicalFile
        target.takeIf { it.parentFile == root && it.name.isNotBlank() }
    }.getOrNull()

    /** Old backups may contain another Android user's data directory. Check the resource suffix. */
    fun validBackupReference(reference: String, directory: String): Boolean {
        if ('\\' in reference || '\u0000' in reference) return false
        val parts = reference.split('/')
        return parts.none { it == "." || it == ".." } && parts.size >= 2 &&
            parts[parts.lastIndex - 1] == directory && parts.last().isNotBlank() &&
            (File(reference).isAbsolute || parts.size == 2)
    }
}
