package dev.sakura.app.data

import dev.sakura.plugin.PluginIndexEntry
import dev.sakura.plugin.PluginRepository
import org.json.JSONObject
import java.io.File

/** Validate active plugin generations and complete local-book payloads before any live file is changed. */
internal object BackupContents {
    fun validateBook(directory: File, expectedId: String = directory.name, fallbackDirectory: File? = null) {
        fun content(name: String): File = File(directory, name).let { if (!it.exists() && fallbackDirectory != null) File(fallbackDirectory, name) else it }
        require(expectedId.matches(Regex("[a-f0-9-]{36}")))
        val metadata = File(directory, "novel.json")
        require(metadata.isFile && metadata.length() <= 4L * 1024 * 1024)
        val data = JSONObject(metadata.readText())
        require(data.get("title") is String)
        for (field in listOf("summary", "author", "cover")) if (data.has(field)) require(data.get(field) is String)
        if (data.has("importHash")) require(data.getString("importHash").matches(Regex("[a-f0-9]{64}")))
        if (data.has("bookUuid")) {
            val value = data.get("bookUuid")
            require(value is String && LocalBookIdentity.canonical(value) == value)
        }
        if (data.has("originalRetained")) {
            require(data.get("originalRetained") == false)
            require(!data.has("originalName") && !data.has("originalHash"))
        }
        if (data.has("originalName") || data.has("originalHash")) {
            val name = data.getString("originalName")
            require('/' !in name && '\\' !in name && (name.endsWith(".epub") || name.endsWith(".fb2")))
            require(data.getString("originalHash").matches(Regex("[a-f0-9]{64}")))
        }
        val chapters = data.getJSONArray("chapters")
        require(chapters.length() in 1..20_000)
        val ids = dev.sakura.plugin.LocalNovelSource.chapterIds(data)
        if (data.has("chapterSources")) {
            val sources = data.getJSONArray("chapterSources")
            require(sources.length() == chapters.length())
            for (i in 0 until sources.length()) require(sources.get(i) is String && sources.getString(i).length <= 4096)
        }
        if (data.has("nextChapterId")) require(data.get("nextChapterId") is Int && data.getInt("nextChapterId") > ids.maxOrNull()!!)
        if (data.has("nextImageId")) require(data.get("nextImageId") is Int && data.getInt("nextImageId") > 0)
        if (data.has("revisionId")) {
            val revision = data.getString("revisionId")
            require(java.util.UUID.fromString(revision).toString() == revision)
        }
        for (index in 0 until chapters.length()) {
            require(chapters.get(index) is String)
            val chapter = content("chapter-${ids[index]}.html")
            require(chapter.isFile && chapter.length() in 1..32L * 1024 * 1024)
        }
        val cover = data.optString("cover")
        if (cover.isNotBlank()) {
            require(cover.matches(Regex("img-[0-9]+\\.[a-z0-9]+")))
            require(content(cover).isFile)
        }
    }
    suspend fun validate(root: File, plugins: PluginRepository?, selected: Set<BackupGroup> = BackupGroup.entries.toSet()) {
        val sources = File(root, "files/plugins")
        for (manifest in sources.walkTopDown().filter { BackupGroup.Sources in selected }.filter { it.isFile && it.extension == "json" }) {
            val value = JSONObject(manifest.readText())
            val entry = PluginIndexEntry.fromJson(value)
            val script = if (manifest.name == "source.json" && manifest.parentFile != sources) {
                val name = value.getString("script")
                require(name.matches(Regex("[0-9a-f-]{36}\\.js")))
                File(manifest.parentFile, name)
            } else File(manifest.parentFile, manifest.nameWithoutExtension + ".js")
            require(script.isFile && script.length() in 1..5L * 1024 * 1024)
            if (manifest.name == "source.json" && manifest.parentFile != sources) {
                val hash = java.security.MessageDigest.getInstance("SHA-256").digest(entry.id.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                require(manifest.parentFile!!.name == hash)
            } else require(manifest.nameWithoutExtension == entry.id.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            requireNotNull(plugins).validateCode(script.readText(), entry)
        }
        val identities = File(root, "files/chapter_identities")
        for (file in identities.listFiles().orEmpty().filter { it.isFile && BackupGroup.History in selected }) {
            val data = JSONObject(file.readText())
            val novel = data.getString("novel")
            require(file.name == promptHash(novel) + ".json")
            val owners = data.getJSONObject("owners")
            require(owners.keys().asSequence().all { owners.get(it) is String })
        }
        if (BackupGroup.History in selected) for (file in File(root, "files/chapter_catalog").listFiles().orEmpty()) {
            require(file.isFile)
            val book = ChapterCatalog.decode(JSONObject(file.readText()))
            require(file.name == promptHash(libraryKey(book.pluginId, book.path)) + ".json")
        }
        val books = File(root, "files/local_novels")
        for (directory in books.listFiles().orEmpty().filter { it.isDirectory && BackupGroup.Library in selected }) {
            validateBook(directory)
        }
    }
}
