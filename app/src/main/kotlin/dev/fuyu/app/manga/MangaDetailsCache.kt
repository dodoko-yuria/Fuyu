// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.*
import org.koitharu.kotatsu.parsers.model.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val DETAILS_FRESH_MS = 30 * 60 * 1000L
internal class SourceSessionChanged : IOException("Source session changed")

internal data class DetailsSnapshot(val manga: Manga, val fetchedAt: Long) {
    fun fresh(now: Long, lifetime: Long): Boolean =
        now >= fetchedAt && now - fetchedAt < lifetime
}

/** Full source results only. Shelf edits, positions and downloaded files are kept separately. */
internal class MangaDetailsCache(
    private val directory: File,
    private val findSource: (String) -> MangaSource?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val lifetime: Long = DETAILS_FRESH_MS,
    private val maxBytes: Long = 32L * 1024 * 1024,
) {
    private data class Key(val source: String, val id: Long, val session: String)
    private data class Stored(val snapshot: DetailsSnapshot, val session: String)
    private data class Flight(val result: Deferred<Manga>, var waiters: Int = 0)
    private val lock = Any()
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memory = LinkedHashMap<Pair<String, Long>, Stored>(16, 0.75f, true)
    private val flights = mutableMapOf<Key, Flight>()
    private val invalidSources = mutableSetOf<String>()
    private var invalidAll = false
    private var generation = 0L
    private val sourceGeneration = mutableMapOf<String, Long>()

    /** Called on a worker thread. A session mismatch never exposes the previous snapshot. */
    fun snapshot(manga: Manga, session: String): DetailsSnapshot? = synchronized(lock) {
        purgeLocked()
        val key = manga.source.name to manga.id
        val cached = memory[key]
        if (cached != null) {
            if (cached.session == session) return@synchronized cached.snapshot
            memory.remove(key)
        }
        val file = fileFor(key.first, key.second)
        val stored = try {
            if (!file.isFile || file.length() > MAX_ENTRY_BYTES) null
            else DataInputStream(BufferedInputStream(file.inputStream())).use { readRecord(it) }
        } catch (_: Exception) { null }
        if (stored == null || stored.session != session ||
            stored.snapshot.manga.source.name != key.first || stored.snapshot.manga.id != key.second
        ) {
            if (file.exists()) file.delete()
            null
        } else {
            file.setLastModified(clock().coerceAtLeast(1L))
            rememberLocked(key, stored)
            stored.snapshot
        }
    }

    /** Coalesce requests for the same title and session, including explicit refreshes. */
    suspend fun fetch(
        manga: Manga, session: String, force: Boolean = false,
        currentSession: () -> String, load: suspend () -> Manga,
    ): Manga = withContext(Dispatchers.IO) {
        if (!force) snapshot(manga, session)?.takeIf { it.fresh(clock(), lifetime) }?.let {
            if (currentSession() != session) throw SourceSessionChanged()
            return@withContext it.manga
        }
        val key = Key(manga.source.name, manga.id, session)
        val flight = synchronized(lock) {
            (flights[key] ?: run {
                val epoch = generation
                val sourceEpoch = sourceGeneration[key.source] ?: 0L
                val deferred = work.async(start = CoroutineStart.LAZY) {
                    val result = load()
                    currentCoroutineContext().ensureActive()
                    check(result.source.name == key.source && result.id == key.id) { "Unexpected title" }
                    if (result.chapters == null) throw IOException("Source returned incomplete details")
                    if (currentSession() != session) throw SourceSessionChanged()
                    synchronized(lock) {
                        if (generation == epoch && (sourceGeneration[key.source] ?: 0L) == sourceEpoch) {
                            purgeLocked()
                            if (sensitiveUrls(result)) {
                                memory.remove(key.source to key.id)
                                fileFor(key.source, key.id).delete()
                            } else {
                                val stored = Stored(DetailsSnapshot(result, clock()), session)
                                rememberLocked(key.source to key.id, stored)
                                writeLocked(key.source, key.id, stored)
                            }
                        }
                    }
                    result
                }
                Flight(deferred).also { flights[key] = it }.also {
                    deferred.invokeOnCompletion { synchronized(lock) { if (flights[key]?.result === deferred) flights.remove(key) } }
                }
            }).also { it.waiters++ }
        }
        try {
            flight.result.await().also { if (currentSession() != session) throw SourceSessionChanged() }
        } finally {
            synchronized(lock) {
                flight.waiters--
                if (flight.waiters == 0 && !flight.result.isCompleted) {
                    if (flights[key] === flight) flights.remove(key)
                    flight.result.cancel()
                }
            }
        }
    }

    /** Invalidation is immediate in memory. Disk removal happens on an IO worker. */
    fun invalidate(source: String? = null) {
        synchronized(lock) {
            if (source == null) {
                generation++
                invalidAll = true
                invalidSources.clear()
                memory.clear()
            } else {
                sourceGeneration[source] = (sourceGeneration[source] ?: 0L) + 1
                invalidSources.add(source)
                memory.entries.removeAll { it.key.first == source }
            }
            val affected = flights.filterKeys { source == null || it.source == source }.values.map { it.result }
            flights.entries.removeAll { source == null || it.key.source == source }
            affected.forEach { it.cancel(CancellationException("Details cache invalidated")) }
        }
        work.launch { synchronized(lock) { purgeLocked() } }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        invalidate()
        synchronized(lock) { purgeLocked() }
    }

    suspend fun size(): Long = withContext(Dispatchers.IO) {
        synchronized(lock) { purgeLocked(); directory.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    internal fun close() { work.cancel() }

    private fun rememberLocked(key: Pair<String, Long>, value: Stored) {
        memory[key] = value
        while (memory.size > 64) memory.remove(memory.entries.first().key)
    }

    private fun sourceDir(source: String) = File(directory, digest(source))
    private fun fileFor(source: String, id: Long) = File(sourceDir(source), digest(mangaKey(source, id)) + ".bin")

    private fun purgeLocked() {
        if (invalidAll) {
            directory.deleteRecursively()
            invalidAll = false
            invalidSources.clear()
        } else if (invalidSources.isNotEmpty()) {
            invalidSources.forEach { sourceDir(it).deleteRecursively() }
            invalidSources.clear()
        }
    }

    private fun writeLocked(source: String, id: Long, value: Stored) {
        val manga = value.snapshot.manga
        val target = fileFor(source, id)
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            DataOutputStream(BufferedOutputStream(LimitedOutputStream(temp.outputStream(), MAX_ENTRY_BYTES))).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(FORMAT)
                out.writeLong(value.snapshot.fetchedAt)
                out.string(value.session)
                out.manga(manga)
            }
            if (temp.length() > MAX_ENTRY_BYTES) throw IOException("Details too large")
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            target.setLastModified(clock().coerceAtLeast(1L))
            trimLocked()
        } catch (_: Exception) {
            // A disk failure must never prevent reading a successful source result.
        } finally { temp.delete() }
    }

    private fun trimLocked() {
        val files = directory.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
        var bytes = files.sumOf { it.length() }
        for (file in files) {
            if (bytes <= maxBytes) break
            val length = file.length()
            if (file.delete()) bytes -= length
        }
    }

    private fun readRecord(input: DataInputStream): Stored {
        require(input.readInt() == MAGIC && input.readInt() == FORMAT)
        val time = input.readLong()
        require(time > 0)
        val session = input.string()
        val manga = input.manga()
        require(input.read() == -1)
        return Stored(DetailsSnapshot(manga, time), session)
    }

    private fun DataInputStream.manga(): Manga {
        val source = source(string())
        val id = readLong()
        val title = string()
        val altTitles = strings().toSet()
        val url = string()
        val publicUrl = string()
        val rating = readFloat()
        val content = nullable()?.let { ContentRating.valueOf(it) }
        val cover = nullable()
        val tags = List(count()) { MangaTag(string(), string(), source(string())) }.toSet()
        val state = nullable()?.let { org.koitharu.kotatsu.parsers.model.MangaState.valueOf(it) }
        val authors = strings().toSet()
        val largeCover = nullable()
        val description = nullable()
        val chapters = List(count()) {
            MangaChapter(readLong(), nullable(), readFloat(), readInt(), string(), nullable(), readLong(), nullable(), source(string()))
        }
        return Manga(id, title, altTitles, url, publicUrl, rating, content, cover, tags, state, authors, largeCover, description, chapters, source)
    }

    private fun source(name: String): MangaSource = requireNotNull(findSource(name)) { "Unknown source" }

    private fun DataOutputStream.manga(manga: Manga) {
        string(manga.source.name)
        writeLong(manga.id)
        string(manga.title)
        strings(manga.altTitles)
        string(manga.url)
        string(manga.publicUrl)
        writeFloat(manga.rating)
        nullable(manga.contentRating?.name)
        nullable(manga.coverUrl)
        count(manga.tags.size)
        manga.tags.forEach { string(it.title); string(it.key); string(it.source.name) }
        nullable(manga.state?.name)
        strings(manga.authors)
        nullable(manga.largeCoverUrl)
        nullable(manga.description)
        val chapters = requireNotNull(manga.chapters)
        count(chapters.size)
        chapters.forEach {
            writeLong(it.id); nullable(it.title); writeFloat(it.number); writeInt(it.volume)
            string(it.url); nullable(it.scanlator); writeLong(it.uploadDate); nullable(it.branch); string(it.source.name)
        }
    }

    companion object {
        private const val MAGIC = 0x46555955
        private const val FORMAT = 1
        private const val MAX_ENTRY_BYTES = 8L * 1024 * 1024
        private const val MAX_STRING_BYTES = 1024 * 1024
        private const val MAX_COUNT = 50000

        private fun DataInputStream.count(): Int = readInt().also { require(it in 0..MAX_COUNT) }
        private fun DataOutputStream.count(value: Int) { require(value in 0..MAX_COUNT); writeInt(value) }
        private fun DataInputStream.string(): String {
            val size = readInt()
            require(size in 0..MAX_STRING_BYTES)
            return ByteArray(size).also { readFully(it) }.toString(Charsets.UTF_8)
        }
        private fun DataOutputStream.string(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_STRING_BYTES)
            writeInt(bytes.size); write(bytes)
        }
        private fun DataInputStream.nullable(): String? = if (readBoolean()) string() else null
        private fun DataOutputStream.nullable(value: String?) { writeBoolean(value != null); if (value != null) string(value) }
        private fun DataInputStream.strings(): List<String> = List(count()) { string() }
        private fun DataOutputStream.strings(values: Collection<String>) { count(values.size); values.forEach { string(it) } }
        private fun sensitiveUrls(manga: Manga): Boolean =
            (listOfNotNull(manga.url, manga.publicUrl, manga.coverUrl, manga.largeCoverUrl) +
                manga.chapters.orEmpty().map { it.url }).any(::containsSecretUrl)

        private fun containsSecretUrl(url: String): Boolean {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return true
            if (uri.rawUserInfo != null || uri.rawFragment != null ||
                uri.scheme?.lowercase()?.let { it != "http" && it != "https" } == true) return true
            if (uri.path.orEmpty().contains(Regex("(?i)/(token|secret|password|auth|session|signature|credential)/"))) return true
            return uri.rawQuery?.split('&')?.any {
                val name = runCatching { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") }.getOrDefault("")
                name.contains(Regex("(?i)(token|secret|password|passwd|auth|session|signature|api.?key|access.?key|credential|^sig$|^key$)"))
            } == true
        }
    }

    private class LimitedOutputStream(out: OutputStream, private val limit: Long) : FilterOutputStream(out) {
        private var written = 0L
        private fun reserve(count: Int) {
            if (count < 0 || written + count > limit) throw IOException("Details too large")
            written += count
        }
        override fun write(value: Int) { reserve(1); out.write(value) }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            reserve(length)
            out.write(bytes, offset, length)
        }
    }
}

internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
