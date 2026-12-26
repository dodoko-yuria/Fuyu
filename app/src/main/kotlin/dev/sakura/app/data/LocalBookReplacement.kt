package dev.sakura.app.data

import dev.sakura.plugin.LocalNovelSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** A revision publishes fresh files before switching the ordered chapter index. */
internal object LocalBookReplacement {
    private val imageName = Regex("img-([0-9]+)\\.[a-z0-9]+")
    private val chapterName = Regex("chapter-([0-9]+)\\.html")
    private val fileName = Regex("(chapter-[0-9]+\\.html|img-[0-9]+\\.[a-z0-9]+)")
    private fun meta(dir: File) = JSONObject(File(dir, "novel.json").readText())
    private fun digest(file: File): String {
        require(file.isFile)
        return file.inputStream().use { input ->
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
            hash.digest().joinToString("") { "%02x".format(it) }
        }
    }

    internal data class Chapter(val id: Int, val title: String, val source: String, val signature: String, val text: String)

    private fun references(id: String) = Regex(Regex.escape(LocalNovelSource.ORIGIN + id + "/") + "(img-[0-9]+\\.[a-z0-9]+)")

    private fun chapters(dir: File, id: String, data: JSONObject, hashes: MutableMap<String, String>, checkActive: () -> Unit): List<Chapter> {
        val titles = data.getJSONArray("chapters")
        val ids = LocalNovelSource.chapterIds(data)
        val sources = data.optJSONArray("chapterSources")
        return ids.mapIndexed { index, chapterId ->
            checkActive()
            val html = File(dir, "chapter-$chapterId.html").readText()
            val normalized = references(id).replace(html) {
                "image-sha256:" + hashes.getOrPut(it.groupValues[1]) { digest(File(dir, it.groupValues[1])) }
            }
            val signature = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val text = org.jsoup.Jsoup.parseBodyFragment(html).body().text()
            val textSignature = text.takeIf { it.isNotBlank() }?.let {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray(Charsets.UTF_8))
                    .joinToString("") { byte -> "%02x".format(byte) }
            }.orEmpty()
            Chapter(chapterId, titles.getString(index), sources?.optString(index).orEmpty(), signature, textSignature)
        }
    }

    /** Pair unique matches only; never infer identity from chapter position. */
    private fun match(
        old: List<Chapter>, next: List<Chapter>, key: (Chapter) -> String?,
        paired: MutableMap<Int, Int>,
    ) {
        val used = paired.values.toSet()
        val left = old.filter { it.id !in paired }.mapNotNull { c -> key(c)?.let { it to c.id } }.groupBy({ it.first }, { it.second })
        val right = next.filter { it.id !in used }.mapNotNull { c -> key(c)?.let { it to c.id } }.groupBy({ it.first }, { it.second })
        for ((value, ids) in left) {
            val a = ids.singleOrNull() ?: continue
            val b = right[value]?.singleOrNull() ?: continue
            paired[a] = b
        }
    }

    internal data class Comparison(
        val existing: List<Chapter>, val requested: List<Chapter>,
        val unchanged: Map<Int, Int>, val paired: Map<Int, Int>,
        val oldPath: String, val incomingPath: String, val oldMetadata: String, val incomingMetadata: String,
        val oldHashes: Map<String, String>, val incomingHashes: Map<String, String>,
    )

    private fun metadataKey(data: JSONObject): String = listOf("chapters", "chapterIds", "chapterSources", "bookUuid", "revisionId", "importHash")
        .joinToString("\u0000") { data.opt(it)?.toString().orEmpty() }

    fun inspect(old: File, incoming: File, incomingId: String, checkActive: () -> Unit): Comparison {
        BackupContents.validateBook(old)
        BackupContents.validateBook(incoming, incomingId)
        val before = meta(old)
        val after = meta(incoming)
        val oldHashes = mutableMapOf<String, String>()
        val incomingHashes = mutableMapOf<String, String>()
        val existing = chapters(old, old.name, before, oldHashes, checkActive)
        val requested = chapters(incoming, incomingId, after, incomingHashes, checkActive)
        val paired = linkedMapOf<Int, Int>()
        match(existing, requested, { c -> c.source.takeIf { it.isNotBlank() }?.let { it + "\u0000" + c.signature } }, paired)
        match(existing, requested, { it.signature }, paired)
        val unchanged = paired.toMap()
        val sameUuid = LocalBookIdentity.canonical(before.optString("bookUuid"))?.let {
            it == LocalBookIdentity.canonical(after.optString("bookUuid"))
        } == true
        if (sameUuid) {
            match(existing, requested, { titleKey(it) }, paired)
            match(existing, requested, { it.source.takeIf(String::isNotBlank) }, paired)
        }
        return Comparison(existing, requested, unchanged, paired, old.canonicalPath, incoming.canonicalPath,
            metadataKey(before), metadataKey(after), oldHashes, incomingHashes)
    }

    private fun titleKey(c: Chapter): String? = c.title.trim().lowercase(java.util.Locale.ROOT)
        .takeIf { it.isNotEmpty() && it.toIntOrNull() == null }

    /** Do not append ambiguous duplicates or possible edits as new chapters. */
    private fun additions(comparison: Comparison): List<Chapter> {
        val existing = comparison.existing
        val pairedIncoming = comparison.paired.values.toSet()
        val signatures = existing.mapTo(hashSetOf()) { it.signature }
        val text = existing.mapNotNullTo(hashSetOf()) { it.text.takeIf(String::isNotBlank) }
        val titles = existing.mapNotNullTo(hashSetOf(), ::titleKey)
        val incomingById = comparison.requested.associateBy { it.id }
        // Repacked spines may reuse a path whose old chapter is already matched at a different path.
        val sources = existing.mapNotNullTo(hashSetOf()) { old ->
            val matched = comparison.unchanged[old.id]?.let(incomingById::get)
            old.source.takeIf { it.isNotBlank() && (matched == null || matched.source == it) }
        }
        val unresolvedAnonymous = existing.any { it.id !in comparison.paired && it.source.isBlank() && titleKey(it) == null }
        val result = mutableListOf<Chapter>()
        for (c in comparison.requested) {
            if (c.id in pairedIncoming || c.signature in signatures ||
                (c.text.isNotBlank() && c.text in text) || titleKey(c)?.let { it in titles } == true ||
                (c.source.isNotBlank() && c.source in sources) ||
                (unresolvedAnonymous && c.source.isBlank() && titleKey(c) == null)) continue
            result.add(c)
            signatures.add(c.signature)
            if (c.text.isNotBlank()) text.add(c.text)
            if (c.source.isNotBlank()) sources.add(c.source)
        }
        return result
    }

    fun appendedCount(old: File, incoming: File, incomingId: String, checkActive: () -> Unit): Int =
        appendedCount(inspect(old, incoming, incomingId, checkActive))

    fun appendedCount(comparison: Comparison): Int = additions(comparison).size

    /** Both modes use the same staged publication, permanent IDs and recovery journal. */
    fun prepare(old: File, incoming: File, incomingId: String, revision: String,
        overwrite: Boolean = true, inspection: Comparison? = null, checkActive: () -> Unit): JSONObject {
        val before = meta(old)
        val incomingMetadata = meta(incoming)
        val comparison = inspection ?: inspect(old, incoming, incomingId, checkActive)
        check(comparison.oldPath == old.canonicalPath && comparison.incomingPath == incoming.canonicalPath &&
            comparison.oldMetadata == metadataKey(before) && comparison.incomingMetadata == metadataKey(incomingMetadata)) {
            "Book revision changed during confirmation; retry import"
        }
        val existing = comparison.existing
        val requested = if (overwrite) comparison.requested else additions(comparison)
        val unchanged = if (overwrite) comparison.unchanged else emptyMap()
        val paired = if (overwrite) comparison.paired else emptyMap()
        val after = if (overwrite) incomingMetadata else JSONObject(before.toString())
        require(overwrite || requested.isNotEmpty())
        require((if (overwrite) requested.size else existing.size + requested.size) <= 20_000)
        val prepared = File(incoming, ".revision").apply { check(mkdir()) }
        val existingFiles = old.listFiles().orEmpty().filter { it.isFile }
        val lastChapter = maxOf(existing.maxOf { it.id }, existingFiles.mapNotNull {
            chapterName.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: 0)
        var nextChapter = maxOf(Math.addExact(lastChapter, 1), before.optInt("nextChapterId", 1))
        val unchangedByIncoming = unchanged.entries.associate { it.value to it.key }
        val newIds = requested.associate { chapter ->
            chapter.id to (unchangedByIncoming[chapter.id] ?: nextChapter.also { nextChapter = Math.addExact(it, 1) })
        }

        val oldImages = existingFiles.filter { imageName.matches(it.name) }.sortedBy { it.name }
        val lastImage = oldImages.mapNotNull { imageName.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        var nextImage = maxOf(Math.addExact(lastImage, 1), before.optInt("nextImageId", 1))
        val byHash = linkedMapOf<String, String>()
        oldImages.forEach { checkActive(); byHash.putIfAbsent(comparison.oldHashes[it.name] ?: digest(it), it.name) }
        val imageMap = mutableMapOf<String, String>()
        val needed = requested.flatMapTo(hashSetOf()) { chapter ->
            checkActive()
            references(incomingId).findAll(File(incoming, "chapter-${chapter.id}.html").readText())
                .map { it.groupValues[1] }.toList()
        }
        if (overwrite) incomingMetadata.optString("cover").takeIf { it.isNotEmpty() }?.let { needed.add(it) }
        for (file in incoming.listFiles().orEmpty().filter { it.isFile && imageName.matches(it.name) && it.name in needed }.sortedBy { it.name }) {
            checkActive()
            val hash = comparison.incomingHashes[file.name] ?: digest(file)
            val name = byHash[hash] ?: run {
                val allocated = "img-$nextImage.${file.extension}"
                nextImage = Math.addExact(nextImage, 1)
                byHash[hash] = allocated
                allocated
            }
            imageMap[file.name] = name
            val target = File(prepared, name)
            if (!target.exists()) file.copyTo(target)
        }

        val keepImages = linkedSetOf<String>()
        val targetPrefix = LocalNovelSource.ORIGIN + old.name + "/"
        for (chapter in requested) {
            checkActive()
            val assigned = newIds.getValue(chapter.id)
            val target = File(prepared, "chapter-$assigned.html")
            val previousId = unchangedByIncoming[chapter.id]
            val html = if (previousId != null) File(old, "chapter-$previousId.html").readText()
                else references(incomingId).replace(File(incoming, "chapter-${chapter.id}.html").readText()) {
                    targetPrefix + imageMap.getValue(it.groupValues[1])
                }
            target.writeText(html)
            for (ref in references(old.name).findAll(html)) {
                val name = ref.groupValues[1]
                keepImages.add(name)
                val image = File(prepared, name)
                if (!image.exists()) File(old, name).copyTo(image)
            }
        }
        val cover = if (overwrite) after.optString("cover").takeIf { it.isNotEmpty() }?.let { imageMap.getValue(it) }.orEmpty()
            else before.optString("cover")
        if (cover.isNotEmpty()) keepImages.add(cover)
        prepared.listFiles().orEmpty().filter { imageName.matches(it.name) && it.name !in keepImages }.forEach { check(it.delete()) }
        val ordered = if (overwrite) requested.map { newIds.getValue(it.id) } else existing.map { it.id } + requested.map { newIds.getValue(it.id) }
        if (!overwrite) {
            after.put("chapters", JSONArray((existing + requested).map { it.title }))
            after.put("chapterSources", JSONArray((existing + requested).map { it.source }))
            // Do not claim another book's file hash or UUID during a manual append.
            if (LocalBookIdentity.canonical(before.optString("bookUuid")) ==
                LocalBookIdentity.canonical(incomingMetadata.optString("bookUuid"))) {
                incomingMetadata.optString("importHash").takeIf { it.isNotBlank() }?.let { after.put("importHash", it) }
            }
        }
        after.put("cover", cover).put("chapterIds", JSONArray(ordered))
            .put("nextChapterId", nextChapter).put("nextImageId", nextImage)
            .put("revisionId", revision).put("updatedInPlace", true)
        // Retain a recorded legacy archive's ownership, not its contents in the active book.
        if (before.has("originalName") && before.has("originalHash")) {
            after.remove("originalRetained")
            after.put("originalName", before.getString("originalName")).put("originalHash", before.getString("originalHash"))
        }
        File(prepared, "novel.json").writeText(after.toString())
        BackupContents.validateBook(prepared, old.name, fallbackDirectory = if (overwrite) null else old)
        // The journal must never reference unflushed staged content.
        prepared.listFiles().orEmpty().filter { it.isFile }.forEach { file ->
            checkActive()
            FileOutputStream(file, true).use { it.fd.sync() }
        }

        val mapping = JSONObject()
        paired.forEach { (from, to) -> mapping.put("${old.name}/$from", "${old.name}/${newIds.getValue(to)}") }
        val obsolete = if (overwrite) existing.filter { it.id !in unchanged }.map { "${old.name}/${it.id}" } else emptyList()
        return JSONObject().put("revision", revision).put("overwrite", overwrite).put("matches", mapping)
            .put("obsolete", JSONArray(obsolete)).put("images", JSONArray(keepImages.toList()))
    }

    fun publish(old: File, incoming: File, plan: JSONObject) {
        if (meta(old).optString("revisionId") == plan.getString("revision")) return
        val prepared = File(incoming, ".revision")
        BackupContents.validateBook(prepared, old.name, fallbackDirectory = if (plan.optBoolean("overwrite", true)) null else old)
        val next = meta(prepared)
        require(next.getString("revisionId") == plan.getString("revision"))
        val tmp = File(incoming, ".revision-copy")
        try {
            for (file in prepared.listFiles().orEmpty().filter { fileName.matches(it.name) }) {
                val destination = File(old, file.name)
                if (destination.exists()) {
                    check(file.length() == destination.length() && digest(file) == digest(destination)) { "Conflicting revision file" }
                    continue
                }
                FileOutputStream(tmp).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    output.fd.sync()
                }
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            writeAtomic(File(old, "novel.json"), next.toString())
            BackupContents.validateBook(old)
        } finally { tmp.delete() }
    }

    fun mapping(plan: JSONObject): Map<String, String> {
        val value = plan.getJSONObject("matches")
        return value.keys().asSequence().associateWith { value.getString(it) }
    }

    fun obsolete(plan: JSONObject): Set<String> {
        val value = plan.getJSONArray("obsolete")
        return (0 until value.length()).mapTo(linkedSetOf()) { value.getString(it) }
    }

    fun cleanup(old: File, plan: JSONObject) {
        val active = meta(old)
        require(active.getString("revisionId") == plan.getString("revision"))
        if (!plan.optBoolean("overwrite", true)) return
        val ids = LocalNovelSource.chapterIds(active).toSet()
        val array = plan.getJSONArray("images")
        val images = (0 until array.length()).mapTo(hashSetOf()) { array.getString(it) }
        old.listFiles().orEmpty().filter { file ->
            file.isFile && (chapterName.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull()?.let { it !in ids } == true ||
                (imageName.matches(file.name) && file.name !in images))
        }.forEach { check(it.delete()) { "Cannot remove obsolete local content" } }
    }
}
