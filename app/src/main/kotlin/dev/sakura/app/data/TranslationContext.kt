package dev.sakura.app.data

import dev.sakura.plugin.ChapterItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Build a bounded, deterministic reference from completed translations of earlier chapters.
 * No source requests or extra LLM calls. Context belongs to the current chapter's translator
 * branch and compatible translation settings. Unknown/missing predecessors are not guessed.
 */
internal suspend fun TranslationCache.withChapterContext(
    base: TranslationSettings,
    pluginId: String,
    novelPath: String,
    chapterPath: String,
    chapters: List<ChapterItem>,
): TranslationSettings = withContext(Dispatchers.IO) {
    if (!base.prov.isSelected || !base.contextEnabled) return@withContext base
    val current = chapters.firstOrNull { it.path == chapterPath } ?: return@withContext base
    val branch = chapters.filter { it.scanlator == current.scanlator }
    val first = branch.firstOrNull()?.chapterNumber
    val last = branch.lastOrNull()?.chapterNumber
    val ordered = if (first != null && last != null && first > last) branch.asReversed() else branch
    val index = ordered.indexOfFirst { it.path == chapterPath }
    if (index <= 0) return@withContext base
    val depth = base.contextDepth.coerceIn(1, 5)
    val budget = base.contextChars.coerceIn(2000, 8000)
    val predecessors = ordered.subList((index - depth).coerceAtLeast(0), index).asReversed()
    val references = mutableListOf<String>()
    val compatible = base.baseFingerprint()
    val keysSnapshot = keys.value
    var remaining = budget
    for (chapter in predecessors) {
        ensureActive()
        val key = BookmarkRepository.key(pluginId, novelPath, chapter.path)
        if (key !in keysSnapshot) continue
        val stored = get(key) ?: continue
        if (!stored.complete || stored.fingerprint.substringBeforeLast("|context-v1:", stored.fingerprint) != compatible) continue
        val share = minOf(remaining, budget / depth.coerceAtMost(predecessors.size))
        if (share <= 0) break
        // Traverse paragraphs backwards and retain only their tail; do not concatenate whole chapters.
        val parts = ArrayDeque<String>()
        var count = 0
        for (paragraph in stored.items.asReversed()) {
            val text = paragraph?.let(TranslationIntegrity::plain)?.trim().orEmpty()
            if (text.isEmpty()) continue
            val room = share - count
            if (room <= 0) break
            val tail = text.takeLast(room)
            parts.addFirst(tail)
            count += tail.length + 1
        }
        val excerpt = parts.joinToString("\n").takeLast(share)
        if (excerpt.isNotBlank()) {
            references.add(excerpt)
            remaining -= excerpt.length
        }
    }
    // JSON escaping can increase the actual character count; cap serialized payload as well.
    val chronological = references.asReversed().toMutableList()
    var payload = JSONArray(chronological).toString()
    while (payload.length > budget && chronological.isNotEmpty()) {
        val overflow = payload.length - budget
        val old = chronological.first()
        if (old.length <= overflow) chronological.removeAt(0)
        else chronological[0] = old.takeLast(old.length - overflow)
        payload = JSONArray(chronological).toString()
    }
    if (chronological.isEmpty()) base else base.copy(contextSnapshot = payload)
}
