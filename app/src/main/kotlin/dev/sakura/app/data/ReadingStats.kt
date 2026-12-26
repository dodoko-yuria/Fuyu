package dev.sakura.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Duration is monotonic elapsed time, never wall-clock time. */
class ReadingStats(private val context: Context) {
    private val file = RepositorySnapshot(File(context.filesDir, "reading_stats.json"))
    data class Entry(
        val title: String,
        val millis: Long,
        val days: Map<String, Long> = emptyMap(),
        // Null means a legacy entry whose chapter count comes from existing reading flags.
        val completedChapters: Set<String>? = null,
    )
    private val _entries = MutableStateFlow(load())
    val entries = _entries.asStateFlow()
    private fun load(): Map<String, Entry> = file.read(emptyMap()) { text ->
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { key ->
            val item = json.getJSONObject(key)
            Entry(
                item.optString("title"),
                item.optLong("millis").coerceAtLeast(0),
                item.optJSONObject("days")?.let { days ->
                    days.keys().asSequence().associateWith { date -> days.optLong(date).coerceAtLeast(0) }
                }.orEmpty(),
                item.optJSONArray("completedChapters")?.let { chapters ->
                    (0 until chapters.length()).mapTo(linkedSetOf()) { chapters.getString(it) }
                },
            )
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writer = ConflatedSnapshotWriter(scope, { _entries.value }) { next ->
        val json = JSONObject()
        next.forEach { (key, entry) ->
            val value = JSONObject().put("title", entry.title).put("millis", entry.millis)
                .put("days", JSONObject(entry.days))
            entry.completedChapters?.let { value.put("completedChapters", JSONArray(it.toList())) }
            json.put(key, value)
        }
        file.write(json.toString())
    }
    internal suspend fun flush() = writer.flush()

    /** Return exactly the removed entries for an optional library undo. */
    internal fun takeNovels(keys: Set<String>): Map<String, Entry> = synchronized(RepositorySnapshot.monitor) {
        val removed = _entries.value.filterKeys { it in keys }
        if (removed.isNotEmpty()) {
            _entries.updateRepository { it - keys }
            writer.request()
        }
        removed
    }

    internal fun forgetNovel(key: String) { takeNovels(setOf(key)) }
    internal fun forgetNovels(keys: Set<String>) { takeNovels(keys) }

    /** Do not overwrite any time or chapters recorded after the removal. */
    internal fun restoreRemoved(removed: Map<String, Entry>) {
        if (removed.isEmpty()) return
        _entries.updateRepository { current ->
            val next = current.toMutableMap()
            removed.forEach { (key, old) ->
                val fresh = next[key]
                next[key] = if (fresh == null) old else Entry(
                    fresh.title.ifBlank { old.title },
                    plusTime(old.millis, fresh.millis),
                    (old.days.keys + fresh.days.keys).associateWith { date ->
                        plusTime(old.days[date] ?: 0L, fresh.days[date] ?: 0L)
                    },
                    if (old.completedChapters == null || fresh.completedChapters == null) null
                    else old.completedChapters + fresh.completedChapters,
                )
            }
            next.toMap()
        }
        writer.request()
    }

    /** Historical completed chapters stay counted even if they disappear from the edition. */
    internal fun reviseLocal(key: String, title: String, legacyRead: Set<String>, matches: Map<String, String>) {
        _entries.updateRepository { current ->
            val previous = current[key] ?: return@updateRepository current
            val completed = (previous.completedChapters ?: legacyRead).mapTo(linkedSetOf()) { matches[it] ?: it }
            current + (key to previous.copy(title = title, completedChapters = completed))
        }
        writer.request()
    }

    /** Move accumulated data once. Only proven chapter matches share a target identifier. */
    internal suspend fun mergeNovel(
        from: String,
        to: String,
        targetTitle: String,
        library: LibraryRepository,
        history: HistoryRepository,
    ): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        require(from != to)
        val workContext = coroutineContext
        val matches = LocalBookUpdate.matches(dev.sakura.plugin.LocalNovelSource.root(context), from, to) {
            workContext.ensureActive()
        }
        workContext.ensureActive()
        synchronized(RepositorySnapshot.monitor) {
            val current = _entries.value
            val source = current[from] ?: return@synchronized false
            val target = current[to]
            val lib = library.state.value
            if (target == null && lib.items.none { libraryKey(it.pluginId, it.path) == to } &&
                history.state.value.none { libraryKey(it.pluginId, it.path) == to }) return@synchronized false
            if (LocalBookDeletion.blocked(from) || LocalBookDeletion.blocked(to)) return@synchronized false
            val sourceChapters = source.completedChapters ?: lib.read[from].orEmpty()
            val targetChapters = if (target == null) emptySet() else target.completedChapters ?: lib.read[to].orEmpty()
            val mapped = sourceChapters.mapTo(linkedSetOf()) { chapter ->
                matches[chapter] ?: importedChapter(from, to, chapter)
            }
            val oldDays = target?.days.orEmpty()
            val combined = Entry(
                targetTitle.ifBlank { target?.title ?: to.substringAfter('|') },
                plusTime(target?.millis ?: 0L, source.millis),
                (oldDays.keys + source.days.keys).associateWith { date ->
                    plusTime(oldDays[date] ?: 0L, source.days[date] ?: 0L)
                },
                targetChapters + mapped,
            )
            _entries.updateRepository { (it - from) + (to to combined) }
            writer.request()
            true
        }
    }

    // Namespace unmatched chapters; a later merge preserves their identity.
    private fun importedChapter(from: String, to: String, chapter: String): String {
        if (chapter.startsWith("\u0000")) {
            val origin = chapter.drop(1).substringBefore('\u0000')
            return if (origin == to) chapter.drop(1).substringAfter('\u0000') else chapter
        }
        return "\u0000" + from + "\u0000" + chapter
    }

    private fun plusTime(old: Long, extra: Long): Long = old + extra.coerceAtMost(Long.MAX_VALUE - old)
    private fun displayTitle(key: String, title: String, previous: Entry?): String =
        title.ifBlank { previous?.title.orEmpty().ifBlank { key.substringAfter('|') } }

    /** Register a viewed novel without counting reading time or completed chapters. */
    internal fun ensureNovel(key: String, title: String) {
        synchronized(RepositorySnapshot.monitor) {
            if (key in _entries.value || LocalBookDeletion.blocked(key)) return
            _entries.updateRepository { current ->
                current + (key to Entry(displayTitle(key, title, null), 0L, completedChapters = emptySet()))
            }
            writer.request()
        }
    }

    fun add(key: String, title: String, millis: Long) {
        if (millis <= 0L) return
        val date = java.time.LocalDate.now().toString()
        _entries.updateRepository { current ->
            val prev = current[key]
            val days = prev?.days.orEmpty()
            current + (key to Entry(
                displayTitle(key, title, prev),
                plusTime(prev?.millis ?: 0L, millis),
                days + (date to plusTime(days[date] ?: 0L, millis)),
                if (prev == null) emptySet() else prev.completedChapters,
            ))
        }
        writer.request()
    }

    /** New statistics count chapters completed during reading, independently of saved read flags. */
    internal fun markCompleted(key: String, title: String, chapterPath: String) {
        _entries.updateRepository { current ->
            val previous = current[key]
            val entry = previous ?: Entry(displayTitle(key, title, null), 0L, completedChapters = emptySet())
            val chapters = entry.completedChapters
            if (chapters == null || chapterPath in chapters) current
            else current + (key to entry.copy(completedChapters = chapters + chapterPath))
        }
        writer.request()
    }
}
