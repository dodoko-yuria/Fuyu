package dev.sakura.app.data

import java.security.DigestInputStream
import java.security.MessageDigest

/** Read a new source once and verify the bytes the destination actually retained. */
internal fun copyVerified(
    source: DownloadStorage,
    destination: DownloadStorage,
    name: String,
    onCreated: (String) -> Unit,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val expected = if (destination.exists(name)) source.input(name).sha256() else {
        destination.writeNew(name) { output ->
            source.input(name).use { input ->
                DigestInputStream(input, digest).copyTo(output, 64 * 1024)
            }
        }
        onCreated(name)
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    check(destination.input(name).sha256() == expected) { "File verification failed: $name" }
}
