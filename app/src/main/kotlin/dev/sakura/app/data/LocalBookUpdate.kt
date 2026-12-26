package dev.sakura.app.data

import dev.sakura.plugin.LocalNovelSource
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONObject

/** Chapter paths of imported books are positional. Only an unchanged prefix may retain them. */
internal object LocalBookUpdate {
    private val imageName = Regex("img-[0-9]+\\.[a-z0-9]+")
    private fun metadata(directory: File) = JSONObject(File(directory, "novel.json").readText())
    private fun digest(file: File): String = file.inputStream().use { input ->
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
        hash.digest().joinToString("") { "%02x".format(it) }
    }
    private fun chapterContent(
        html: String, directory: File, id: String, hashes: MutableMap<String, String>, compareText: Boolean,
    ): Pair<String, List<String>> {
        val body = org.jsoup.Jsoup.parseBodyFragment(html).body()
        val prefix = LocalNovelSource.ORIGIN + id + "/"
        val images = body.select("img").map { image ->
            val url = image.attr("src")
            require(url.startsWith(prefix))
            imageDigest(directory, url.removePrefix(prefix), hashes)
        }
        return (if (compareText) body.text() else "") to images
    }

    private fun imageDigest(directory: File, name: String, cache: MutableMap<String, String>): String =
        cache.getOrPut(name) {
            require(imageName.matches(name))
            val file = File(directory, name)
            require(file.isFile && file.length() in 1..20L * 1024 * 1024)
            digest(file)
        }

    /**
     * UUID equality establishes book identity. The existing prefix must still describe the
     * same chapters because Sakura uses positional chapter keys. Missing identifiers use the
     * previous conservative comparison and require explicit confirmation before adopting a UUID.
     */
    fun rejection(
        old: File, incoming: File, incomingId: String, allowEqual: Boolean = false,
        checkActive: () -> Unit = {},
    ): String? {
        return try {
            val previous = metadata(old)
            val next = metadata(incoming)
            val beforeUuid = LocalBookIdentity.canonical(previous.optString("bookUuid"))
            val afterUuid = LocalBookIdentity.canonical(next.optString("bookUuid"))
            if (beforeUuid != null && beforeUuid != afterUuid) return "UUID mismatch or missing UUID"
            val identified = beforeUuid != null && beforeUuid == afterUuid
            if (previous.opt("originalRetained") != false || next.opt("originalRetained") != false)
                return "legacy retained archive"
            if (!identified && (previous.getString("title") != next.getString("title") ||
                previous.optString("author") != next.optString("author"))) return "legacy metadata mismatch"
            val before = previous.getJSONArray("chapters")
            val after = next.getJSONArray("chapters")
            if (before.length() > after.length()) return "chapter count decreased"
            if (!identified && !allowEqual && before.length() == after.length()) return "no additional chapters"
            val oldHashes = mutableMapOf<String, String>()
            val newHashes = mutableMapOf<String, String>()
            if (!identified) {
                val cover = previous.optString("cover")
                if (cover != next.optString("cover") ||
                    (cover.isNotEmpty() && imageDigest(old, cover, oldHashes) != imageDigest(incoming, cover, newHashes)))
                    return "legacy cover mismatch"
            }
            for (i in 0 until before.length()) {
                checkActive()
                if (!identified && before.getString(i) != after.getString(i)) return "legacy chapter title mismatch"
                val name = "chapter-${i + 1}.html"
                val previousFile = File(old, name)
                val incomingFile = File(incoming, name)
                if (previousFile.length() !in 1..32L * 1024 * 1024 ||
                    incomingFile.length() !in 1..32L * 1024 * 1024) return "missing or oversized chapter"
                val oldHtml = previousFile.readText()
                val newHtml = incomingFile.readText()
                if (!identified && oldHtml != newHtml.replace(LocalNovelSource.ORIGIN + incomingId + "/",
                        LocalNovelSource.ORIGIN + old.name + "/")) return "legacy chapter markup mismatch"
                // Ignore serialization and presentation changes for identified books; preserve existing bytes.
                val oldContent = chapterContent(oldHtml, old, old.name, oldHashes, identified)
                val newContent = chapterContent(newHtml, incoming, incomingId, newHashes, identified)
                if (oldContent.first != newContent.first) return "chapter text changed or reordered"
                if (oldContent.second != newContent.second) return "chapter illustrations changed or reordered"
            }
            null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { "invalid local book data" }
    }

    fun compatible(
        old: File, incoming: File, incomingId: String, allowEqual: Boolean = false,
        checkActive: () -> Unit = {},
    ): Boolean = rejection(old, incoming, incomingId, allowEqual, checkActive) == null

    /**
     * Keep all existing chapter and image files intact. Rebase incoming image references by
     * content hash, append chapters, then atomically publish metadata. Retry is idempotent.
     */
    fun publish(old: File, incoming: File, incomingId: String) {
        val rejection = rejection(old, incoming, incomingId, allowEqual = true)
        check(rejection == null) { "Local book is no longer compatible: $rejection" }
        val previous = metadata(old)
        val next = metadata(incoming)
        val before = previous.getJSONArray("chapters").length()
        val after = next.getJSONArray("chapters").length()
        val tmp = File(incoming, ".append-copy")
        try {
            val existingImages = old.listFiles().orEmpty().filter { it.isFile && imageName.matches(it.name) }.sortedBy { it.name }
            var lastNumber = existingImages.maxOfOrNull { it.nameWithoutExtension.removePrefix("img-").toLong() } ?: 0L
            val byDigest = mutableMapOf<String, String>()
            for (file in existingImages) byDigest.putIfAbsent(digest(file), file.name)
            val mapping = mutableMapOf<String, String>()
            for (file in incoming.listFiles().orEmpty().filter { it.isFile && imageName.matches(it.name) }.sortedBy { it.name }) {
                val hash = digest(file)
                val target = byDigest[hash] ?: run {
                    lastNumber = Math.addExact(lastNumber, 1L)
                    val name = "img-$lastNumber.${file.extension}"
                    val destination = File(old, name)
                    check(!destination.exists())
                    FileOutputStream(tmp).use { output ->
                        file.inputStream().use { it.copyTo(output) }
                        output.fd.sync()
                    }
                    Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    byDigest[hash] = name
                    name
                }
                mapping[file.name] = target
            }
            val incomingPrefix = LocalNovelSource.ORIGIN + incomingId + "/"
            val oldPrefix = LocalNovelSource.ORIGIN + old.name + "/"
            val reference = Regex(Regex.escape(incomingPrefix) + "(img-[0-9]+\\.[a-z0-9]+)")
            for (index in before until after) {
                val name = "chapter-${index + 1}.html"
                val file = File(incoming, name)
                val destination = File(old, name)
                val html = reference.replace(file.readText()) { match -> oldPrefix + mapping.getValue(match.groupValues[1]) }
                if (destination.exists()) {
                    check(destination.readText() == html) { "Conflicting staged chapter" }
                    continue
                }
                FileOutputStream(tmp).use { output ->
                    output.write(html.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            val cover = next.optString("cover")
            next.put("cover", if (cover.isEmpty()) previous.optString("cover") else mapping.getValue(cover))
            writeAtomic(File(old, "novel.json"), next.put("updatedInPlace", true).toString())
            BackupContents.validateBook(old)
        } finally { tmp.delete() }
    }

    private fun validId(id: String) = runCatching { java.util.UUID.fromString(id).toString() == id }.getOrDefault(false)

    /** Match only uniquely identical titles/processed HTML/illustrations, independent of book ID or position. */
    fun matches(root: File, fromKey: String, toKey: String, checkActive: () -> Unit = {}): Map<String, String> {
        val prefix = LocalNovelSource.ID + "|"
        if (!fromKey.startsWith(prefix) || !toKey.startsWith(prefix)) return emptyMap()
        val from = fromKey.removePrefix(prefix)
        val to = toKey.removePrefix(prefix)
        if (!validId(from) || !validId(to)) return emptyMap()
        fun signatures(id: String): Map<String, List<String>> {
            val dir = File(root, id)
            val book = metadata(dir)
            val chapters = book.getJSONArray("chapters")
            val ids = LocalNovelSource.chapterIds(book)
            require(chapters.length() in 1..20_000)
            val images = mutableMapOf<String, String>()
            val pattern = Regex(Regex.escape(LocalNovelSource.ORIGIN + id + "/") + "(img-[0-9]+\\.[a-z0-9]+)")
            val result = mutableMapOf<String, MutableList<String>>()
            for (i in 0 until chapters.length()) {
                checkActive()
                val file = File(dir, "chapter-" + ids[i] + ".html")
                require(file.length() in 1..32L * 1024 * 1024)
                val html = pattern.replace(file.readText()) { match ->
                    "image-sha256:" + images.getOrPut(match.groupValues[1]) { digest(File(dir, match.groupValues[1])) }
                }
                val hash = MessageDigest.getInstance("SHA-256")
                hash.update(chapters.getString(i).toByteArray(Charsets.UTF_8))
                hash.update(0.toByte())
                val signature = hash.digest(html.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
                result.getOrPut(signature) { mutableListOf() }.add(id + "/" + ids[i])
            }
            return result
        }
        return try {
            val source = signatures(from)
            val target = signatures(to)
            source.mapNotNull { (signature, paths) ->
                val a = paths.singleOrNull()
                val b = target[signature]?.singleOrNull()
                if (a == null || b == null) null else a to b
            }.toMap()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }
}
