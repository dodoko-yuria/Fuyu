// SPDX-License-Identifier: GPL-3.0-only
// Based on Kotatsu-Redo core/zip/ZipFilePool. See NOTICE.
package dev.fuyu.app.manga

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

internal fun safeArchivePath(name: String): Boolean =
    name.isNotEmpty() && !name.startsWith("/") && !name.contains('\\') &&
        name.split('/').none { it == ".." || it == "." || it.isEmpty() } && !name.contains('\u0000')

/** Leases keep a ZIP open while a stream is being read, including during invalidation. */
internal object LocalZipPool {
    private const val CAPACITY = 4
    private const val IDLE_MS = 60_000L
    private val slots = Semaphore(CAPACITY, true)
    private val timer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "local-zip-cleanup").apply { isDaemon = true }
    }
    private data class Entry(
        val file: File, val size: Long, val modified: Long, val zip: ZipFile,
        var users: Int = 0, var retired: Boolean = false, var idleSince: Long = 0,
    )
    private val entries = mutableMapOf<String, Entry>()

    fun <T> read(file: File, block: (ZipFile) -> T): T {
        slots.acquire()
        var leased: Entry? = null
        try {
            val path = file.canonicalPath
            val entry = synchronized(entries) {
                val current = entries[path]
                if (current != null && (!file.isFile || current.size != file.length() || current.modified != file.lastModified())) {
                    entries.remove(path)
                    retire(current)
                }
                if (path !in entries && entries.size >= CAPACITY) {
                    entries.entries.firstOrNull { it.value.users == 0 }?.let {
                        entries.remove(it.key)
                        retire(it.value)
                    }
                }
                (entries[path] ?: Entry(file, file.length(), file.lastModified(), ZipFile(file)).also { entries[path] = it })
                    .also { it.users++ }
            }
            leased = entry
            return block(entry.zip)
        } finally {
            leased?.let { entry ->
                synchronized(entries) {
                    entry.users--
                    if (entry.users == 0) {
                        if (entry.retired) entry.zip.close()
                        else {
                            entry.idleSince = System.nanoTime()
                            val stamp = entry.idleSince
                            timer.schedule({
                                synchronized(entries) {
                                    if (entry.users == 0 && entry.idleSince == stamp && !entry.retired) {
                                        entries.remove(entry.file.canonicalPath, entry)
                                        retire(entry)
                                    }
                                }
                            }, IDLE_MS, TimeUnit.MILLISECONDS)
                        }
                    }
                }
            }
            slots.release()
        }
    }

    private fun retire(entry: Entry) {
        entry.retired = true
        if (entry.users == 0) entry.zip.close()
    }

    fun invalidate(file: File) {
        synchronized(entries) { entries.remove(file.canonicalPath)?.let(::retire) }
    }
}
