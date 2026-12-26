package dev.sakura.plugin

import java.util.Base64

/** Keep one stable legacy path while assigning distinct identities to colliding branches. */
object ChapterIdentity {
    private const val PREFIX = "sakura-internal-chapter-v1:"

    fun sourcePath(path: String): String {
        if (!path.startsWith(PREFIX)) return path
        return runCatching {
            val encoded = path.removePrefix(PREFIX).substringBefore('.')
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        }.getOrDefault(path)
    }

    private fun branchPath(path: String, branch: String): String {
        fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
        return PREFIX + encode(path) + "." + encode(branch)
    }

    fun distinct(chapters: List<ChapterItem>, previous: List<ChapterItem>, preferred: String?, remembered: Map<String, String> = emptyMap()): List<ChapterItem> {
        val previouslySplit = previous.filter { sourcePath(it.path) != it.path }.mapTo(hashSetOf()) { sourcePath(it.path) }
        val ambiguousLegacy = previous.groupBy { sourcePath(it.path) }.filterValues {
            it.map { entry -> entry.scanlator.orEmpty() }.distinct().size > 1
        }.keys
        val owners = previous.filter { sourcePath(it.path) == it.path }.groupBy { it.path }
        val grouped = chapters.groupBy { sourcePath(it.path) }
        val legacyOwners = grouped.mapValues { (path, entries) ->
            val old = owners[path].orEmpty()
            val oldBranches = old.map { it.scanlator.orEmpty() }.distinct()
            when {
                remembered.containsKey(path) -> remembered.getValue(path)
                oldBranches.size == 1 -> oldBranches.first()
                path in previouslySplit -> null
                preferred != null && (path in ambiguousLegacy || entries.any { it.scanlator.orEmpty() == preferred }) -> preferred
                else -> entries.first().scanlator.orEmpty()
            }
        }
        return chapters.map { chapter ->
            val raw = sourcePath(chapter.path)
            val group = grouped.getValue(raw)
            val branch = chapter.scanlator.orEmpty()
            if ((group.map { it.scanlator.orEmpty() }.distinct().size <= 1 && raw !in previouslySplit && raw !in ambiguousLegacy && raw !in remembered) || branch == legacyOwners[raw])
                chapter.copy(path = raw)
            else chapter.copy(path = branchPath(raw, branch))
        }
    }
}
