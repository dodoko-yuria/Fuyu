package dev.sakura.app.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keep the previous snapshot until the replacement is complete. */
internal fun writeAtomic(target: File, text: String, durable: Boolean = true) = RepositorySnapshot.writing {
    synchronized(RepositorySnapshot.fileMonitor(target)) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            if (durable) out.fd.sync()
        }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        tmp.delete()
    }
    }
}

/** Retains unreadable repository data in private storage before the next write. */
internal class RepositorySnapshot(private val target: File) {
    companion object {
        val monitor = Any()
        val writers = mutableListOf<java.lang.ref.WeakReference<ConflatedSnapshotWriter<*>>>()
        private val gate = java.util.concurrent.locks.ReentrantReadWriteLock(true)
        private val files = Array(64) { Any() }
        fun fileMonitor(file: File): Any = files[(file.canonicalPath.hashCode() and Int.MAX_VALUE) % files.size]
        fun <T> writing(action: () -> T): T {
            val read = gate.readLock()
            read.lock()
            try { return action() } finally { read.unlock() }
        }
        /** Capture repository states together, then persist/inspect without blocking UI mutations. */
        fun <T> snapshotFiles(action: () -> T): T {
            val write = gate.writeLock()
            write.lock()
            try {
                val captured = synchronized(monitor) {
                    writers.removeAll { it.get() == null }
                    writers.mapNotNull { it.get()?.capture() }
                }
                captured.forEach { it() }
                return action()
            } finally { write.unlock() }
        }
        fun flushAll() = snapshotFiles {}
    }
    private var unreadable = false

    fun <T> read(default: T, decode: (String) -> T): T {
        try {
            val text = android.util.AtomicFile(target).readFully().toString(Charsets.UTF_8)
            BackupValidation.json(target.name, text)
            return decode(text)
        } catch (e: Exception) {
            if (e is java.io.FileNotFoundException && !target.exists()) return default
            unreadable = true
            dev.sakura.plugin.AppLog.w("storage", "Unreadable repository snapshot ${target.name}")
            return default
        }
    }

    fun write(text: String) = writing { synchronized(fileMonitor(target)) {
        if (unreadable && target.exists()) {
            val archive = File(target.parentFile, "corrupt_snapshots")
            if (!archive.isDirectory && !archive.mkdir()) throw java.io.IOException("Cannot preserve repository snapshot")
            val preserved = File(archive, target.name + "-" + java.util.UUID.randomUUID())
            Files.move(target.toPath(), preserved.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        unreadable = false
        writeAtomic(target, text)
    } }
}


internal fun <T> kotlinx.coroutines.flow.MutableStateFlow<T>.updateRepository(change: (T) -> T) =
    synchronized(RepositorySnapshot.monitor) { value = change(value) }
