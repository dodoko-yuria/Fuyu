package dev.sakura.app.data

import android.content.Context
import android.content.ContextWrapper
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sakura.plugin.LocalNovelSource
import dev.sakura.plugin.PluginRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class LocalNovelDeletionAndroidTest {
    private data class TestState(
        val library: LibraryRepository, val history: HistoryRepository, val bookmarks: BookmarkRepository,
        val positions: PositionRepository, val stats: ReadingStats, val translations: TranslationCache,
    )

    private suspend fun isolated(block: suspend (Context, NovelDownloadStorage, LocalNovelImporter, TestState) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "local-delete-" + UUID.randomUUID()
        val root = File(base.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
        }
        try {
            val stats = ReadingStats(context)
            val library = LibraryRepository(context, stats)
            val history = HistoryRepository(context, stats)
            val bookmarks = BookmarkRepository(context)
            val positions = PositionRepository(context)
            val cache = NovelCache(context)
            val plugins = GlobalContext.get().get<PluginRepository>()
            val layout = NovelDownloadStorage(context, plugins, cache, library)
            val operations = OperationHistory(context)
            val downloads = ChapterDownloads(context, plugins, okhttp3.OkHttpClient(), layout, operations)
            val translations = TranslationCache(context, layout, operations, downloads)
            val revisions = LocalBookRevisionState(library, history, bookmarks, positions, stats, downloads, translations, operations)
            block(context, layout, LocalNovelImporter(context, library, cache, layout, revisions),
                TestState(library, history, bookmarks, positions, stats, translations))
        } finally {
            base.deleteSharedPreferences(prefix + "sakura_download_storage")
            root.deleteRecursively()
        }
    }

    @Test fun appendEpubKeepsOldIdentityAndSupportsSeparateImport() = runBlocking {
        isolated { context, layout, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val docs = DocumentFile.fromTreeUri(context, tree)!!
                fun epub(chapters: List<String>): ByteArray = ByteArrayOutputStream().also { bytes ->
                    ZipOutputStream(bytes).use { zip ->
                        val manifest = chapters.indices.joinToString("") { i -> """<item id="c$i" href="c$i.xhtml" media-type="application/xhtml+xml"/>""" }
                        val spine = chapters.indices.joinToString("") { i -> """<itemref idref="c$i"/>""" }
                        val entries = linkedMapOf(
                            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""",
                            "book.opf" to """<package unique-identifier="book"><metadata><identifier id="book">123e4567-e89b-42d3-a456-426614174000</identifier><title>Book</title></metadata><manifest>$manifest</manifest><spine>$spine</spine></package>""",
                        )
                        chapters.forEachIndexed { i, text ->
                            entries["c$i.xhtml"] = "<html><body><h1>Chapter $i</h1><p>$text</p></body></html>"
                        }
                        entries.forEach { (name, value) ->
                            zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
                        }
                    }
                }.toByteArray()
                val original = docs.createFile("application/octet-stream", "old.epub")!!
                val updated = docs.createFile("application/octet-stream", "new.epub")!!
                val changed = docs.createFile("application/octet-stream", "changed.epub")!!
                val oldBytes = epub(listOf("First"))
                val newBytes = epub(listOf("First", "Second"))
                val changedBytes = epub(listOf("Rewritten", "Second", "Third"))
                listOf(original to oldBytes, updated to newBytes, changed to changedBytes).forEach { (doc, bytes) ->
                    context.contentResolver.openOutputStream(doc.uri)!!.use { it.write(bytes) }
                }
                val id = importer.import(original.uri)
                val stats = state.stats
                val key = libraryKey(LocalNovelSource.ID, id)
                stats.add(key, "Book", 60_000L)
                stats.markCompleted(key, "Book", "$id/1")
                val before = LocalNovelSource(context).parseChapter("$id/1")
                val returned = importer.import(updated.uri) { candidates ->
                    val candidate = candidates.single()
                    assertEquals(id, candidate.id)
                    assertEquals(1, candidate.oldCount)
                    assertEquals(2, candidate.newCount)
                    LocalUpdateChoice(candidate.id)
                }
                assertEquals(id, returned)
                assertEquals(2, LocalNovelSource(context).parseNovel(id).chapters.size)
                assertEquals(before, LocalNovelSource(context).parseChapter("$id/1"))
                assertEquals(60_000L, stats.entries.value[key]?.millis)
                assertEquals(setOf("$id/1"), stats.entries.value[key]?.completedChapters)
                assertEquals(id, importer.import(updated.uri))
                val directory = File(LocalNovelSource.root(context), id)
                val beforeNoOp = File(directory, "novel.json").readText()
                assertEquals(id, importer.import(original.uri, targetId = id) { candidates ->
                    assertEquals(0, candidates.single().appendedCount)
                    LocalUpdateChoice(id)
                })
                assertEquals(beforeNoOp, File(directory, "novel.json").readText())
                val cancelled = runCatching { importer.import(changed.uri) { throw kotlinx.coroutines.CancellationException("Cancelled selection") } }
                assertTrue(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                assertEquals(beforeNoOp, File(directory, "novel.json").readText())
                assertEquals(1, state.library.state.value.items.size)
                val separate = importer.import(changed.uri) { candidates ->
                    assertEquals(id, candidates.single().id)
                    assertEquals(1, candidates.single().appendedCount)
                    null
                }
                assertNotEquals(id, separate)
                assertEquals(2, LocalNovelSource(context).parseNovel(id).chapters.size)
                assertTrue(layout.withOriginals { it.names().isEmpty() })
                assertArrayEquals(oldBytes, context.contentResolver.openInputStream(original.uri)!!.use { it.readBytes() })
                stats.flush()
            } finally { reset() }
        }
    }

    @Test fun epubUuidMatchesRepackedEditionAndRestoresLegacyIdentifier() = runBlocking {
        isolated { context, _, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val docs = DocumentFile.fromTreeUri(context, tree)!!
                val uuid = "123e4567-e89b-42d3-a456-426614174000"
                val unrelated = "987e6543-e21b-43d2-a123-426614174001"
                fun png(color: Int): ByteArray = ByteArrayOutputStream().also { output ->
                    val bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(color)
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
                    } finally { bitmap.recycle() }
                }.toByteArray()
                val illustration = png(android.graphics.Color.RED)
                val cover = png(android.graphics.Color.BLUE)
                fun epub(bookUuid: String, title: String, chapters: List<String>, withCover: Boolean): ByteArray =
                    ByteArrayOutputStream().also { bytes ->
                        ZipOutputStream(bytes).use { zip ->
                            val manifest = chapters.indices.joinToString("") { i ->
                                """<item id="c$i" href="c$i.xhtml" media-type="application/xhtml+xml"/>"""
                            }
                            val coverItem = if (withCover) """<item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>""" else ""
                            val spine = chapters.indices.joinToString("") { i -> """<itemref idref="c$i"/>""" }
                            val entries = linkedMapOf(
                                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""".toByteArray(),
                                "book.opf" to """<package unique-identifier="book-id" xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:identifier id="other">isbn:123</dc:identifier><dc:identifier id="book-id">urn:uuid:$bookUuid</dc:identifier><dc:title>$title</dc:title></metadata><manifest>$manifest<item id="pic" href="pic.png" media-type="image/png"/>$coverItem</manifest><spine>$spine</spine></package>""".toByteArray(),
                                "pic.png" to illustration,
                            )
                            if (withCover) entries["cover.png"] = cover
                            chapters.forEachIndexed { index, text ->
                                entries["c$index.xhtml"] = """<html><body><h1>Chapter $index</h1><p>$text</p><img src="pic.png"/></body></html>""".toByteArray()
                            }
                            entries.forEach { (name, value) ->
                                zip.putNextEntry(ZipEntry(name)); zip.write(value); zip.closeEntry()
                            }
                        }
                    }.toByteArray()
                fun file(name: String, bytes: ByteArray): DocumentFile =
                    docs.createFile("application/octet-stream", name)!!.also { doc ->
                        context.contentResolver.openOutputStream(doc.uri)!!.use { it.write(bytes) }
                    }
                val original = file("original.epub", epub(uuid, "Original", listOf("First"), false))
                val updated = file("repacked.epub", epub(uuid.uppercase(), "Renamed", listOf("First", "Second"), true))
                val other = file("other.epub", epub(unrelated, "Renamed", listOf("First", "Second", "Third"), true))
                val rewritten = file("rewritten.epub", epub(uuid, "Renamed", listOf("Different", "Second", "Third"), true))
                val id = importer.import(original.uri)
                val dir = File(LocalNovelSource.root(context), id)
                val metadata = File(dir, "novel.json")
                fun meta() = JSONObject(metadata.readText())
                assertEquals(uuid, meta().getString("bookUuid"))

                // Simulate an import made before embedded identifiers were recorded.
                writeAtomic(metadata, meta().apply { remove("bookUuid") }.toString())
                assertEquals(id, importer.import(original.uri) { error("Identical file needs no update dialog") })
                assertEquals(uuid, meta().getString("bookUuid"))

                val source = LocalNovelSource(context)
                val oldHtml = source.parseChapter("$id/1")
                val stats = state.stats
                val key = libraryKey(LocalNovelSource.ID, id)
                stats.add(key, "Original", 60_000L)
                stats.markCompleted(key, "Original", "$id/1")
                val result = importer.import(updated.uri) { candidates ->
                    val candidate = candidates.single()
                    assertEquals(id, candidate.id)
                    assertEquals(1, candidate.oldCount)
                    assertEquals(2, candidate.newCount)
                    LocalUpdateChoice(candidate.id)
                }
                assertEquals(id, result)
                assertEquals("Original", source.parseNovel(id).name)
                assertEquals(2, source.parseNovel(id).chapters.size)
                assertEquals(oldHtml, source.parseChapter("$id/1"))
                assertTrue(source.parseChapter("$id/2").contains("${LocalNovelSource.ORIGIN}$id/img-1.png"))
                assertArrayEquals(illustration, File(dir, "img-1.png").readBytes())
                assertEquals("", meta().optString("cover"))
                assertFalse(dir.listFiles().orEmpty().any { it.isFile && it.name.startsWith("img-") && it.readBytes().contentEquals(cover) })
                assertEquals(uuid, meta().getString("bookUuid"))
                assertEquals(60_000L, stats.entries.value[key]?.millis)
                assertEquals(setOf("$id/1"), stats.entries.value[key]?.completedChapters)
                val otherId = importer.import(other.uri) { error("Different UUID must not be offered") }
                assertNotEquals(id, otherId)
                assertEquals(id, importer.import(updated.uri) { error("Identical file needs no update dialog") })
                assertEquals(id, importer.import(rewritten.uri) { candidates ->
                    val candidate = candidates.single()
                    assertTrue(candidate.matchedUuid)
                    assertEquals(id, candidate.id)
                    assertEquals(1, candidate.appendedCount)
                    LocalUpdateChoice(id)
                })
                assertEquals(3, source.parseNovel(id).chapters.size)
                assertEquals(oldHtml, source.parseChapter("$id/1"))
                assertEquals(id, importer.import(rewritten.uri) { error("Identical file needs no update dialog") })
                assertEquals(3, source.parseNovel(id).chapters.size)
                // A manual overwrite is available even when the file hash was already imported.
                assertEquals(id, importer.import(updated.uri, targetId = id) { candidates ->
                    assertEquals(id, candidates.single().id)
                    assertEquals(0, candidates.single().appendedCount)
                    LocalUpdateChoice(id, overwrite = true)
                })
                assertEquals("Renamed", source.parseNovel(id).name)
                assertEquals(2, source.parseNovel(id).chapters.size)
                assertArrayEquals(cover, File(dir, meta().getString("cover")).readBytes())
                assertEquals(3, source.parseNovel(otherId).chapters.size)
                stats.flush()
            } finally { reset() }
        }
    }

    @Test fun fb2UuidIdentifiesAnUpdatedEdition() = runBlocking {
        isolated { context, _, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val docs = DocumentFile.fromTreeUri(context, tree)!!
                val uuid = "123e4567-e89b-42d3-a456-426614174000"
                fun fb2(name: String, title: String, chapters: List<String>): DocumentFile {
                    val body = chapters.mapIndexed { i, text ->
                        "<section><title><p>Chapter $i</p></title><p>$text</p></section>"
                    }.joinToString("")
                    val xml = """<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"><description><title-info><book-title>$title</book-title></title-info><document-info><id>$uuid</id></document-info></description><body>$body</body></FictionBook>"""
                    return docs.createFile("application/octet-stream", name)!!.also { doc ->
                        context.contentResolver.openOutputStream(doc.uri)!!.use { it.write(xml.toByteArray()) }
                    }
                }
                val original = fb2("old.fb2", "Original", listOf("First"))
                val updated = fb2("updated.fb2", "Renamed", listOf("First", "Second"))
                val id = importer.import(original.uri)
                val metadata = File(File(LocalNovelSource.root(context), id), "novel.json")
                assertEquals(uuid, JSONObject(metadata.readText()).getString("bookUuid"))
                assertEquals(id, importer.import(updated.uri) { LocalUpdateChoice(it.single().id) })
                assertEquals(id, importer.import(updated.uri))
                assertEquals(2, LocalNovelSource(context).parseNovel(id).chapters.size)
            } finally { reset() }
        }
    }

    @Test fun replacementShrinksReordersAndReconcilesChapterData() = runBlocking {
        isolated { context, layout, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val docs = DocumentFile.fromTreeUri(context, tree)!!
                val uuid = "123e4567-e89b-42d3-a456-426614174000"
                fun epub(name: String, title: String, uuidValue: String, chapters: List<Pair<String, String>>): DocumentFile {
                    val bytes = ByteArrayOutputStream().also { output ->
                        ZipOutputStream(output).use { zip ->
                            val manifest = chapters.joinToString("") { (key, _) ->
                                """<item id="$key" href="$key.xhtml" media-type="application/xhtml+xml"/>"""
                            }
                            val spine = chapters.joinToString("") { (key, _) -> """<itemref idref="$key"/>""" }
                            val entries = linkedMapOf(
                                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""",
                                "book.opf" to """<package unique-identifier="book"><metadata><identifier id="book">$uuidValue</identifier><title>$title</title><dc:description xmlns:dc="http://purl.org/dc/elements/1.1/">$title summary</dc:description></metadata><manifest>$manifest</manifest><spine>$spine</spine></package>""",
                            )
                            for ((key, text) in chapters) entries["$key.xhtml"] = "<html><body><h1>Chapter $key</h1><p>$text</p></body></html>"
                            entries.forEach { (path, content) ->
                                zip.putNextEntry(ZipEntry(path)); zip.write(content.toByteArray()); zip.closeEntry()
                            }
                        }
                    }.toByteArray()
                    return docs.createFile("application/octet-stream", name)!!.also { doc ->
                        context.contentResolver.openOutputStream(doc.uri)!!.use { it.write(bytes) }
                    }
                }
                val original = epub("original.epub", "Original", uuid, listOf("a" to "First", "b" to "Second", "c" to "Third"))
                val revised = epub("revised.epub", "Revised", uuid, listOf("c" to "Third", "b" to "Second edited"))
                val id = importer.import(original.uri)
                val plugin = LocalNovelSource.ID
                val key = libraryKey(plugin, id)
                fun chapter(n: Int) = "$id/$n"
                fun chapterKey(n: Int) = BookmarkRepository.key(plugin, id, chapter(n))
                val source = LocalNovelSource(context)
                val dir = File(LocalNovelSource.root(context), id)
                state.stats.add(key, "Original", 60_000L)
                for (n in 1..3) {
                    state.library.markRead(plugin, id, chapter(n), "Chapter $n")
                    state.stats.markCompleted(key, "Original", chapter(n))
                    state.bookmarks.add(listOf(chapterKey(n)))
                    state.positions.save(plugin, id, chapter(n), n, 20, false)
                    state.positions.save(plugin, id, "${chapter(n)}|web-render", 0, n * 1000, false)
                }
                state.library.markOpened(plugin, id, chapter(2), "Chapter b")
                state.history.record(HistoryItem(plugin, id, "Original", null, emptyMap(), 3, chapter(2), "Chapter b", 42L))
                // No provider calls; store fixture cache records directly.
                state.translations.put(chapterKey(2), "sakura-v2|fixture", listOf(null), null, listOf("Second"), "ru")
                state.translations.put(chapterKey(3), "sakura-v2|fixture", listOf(null), null, listOf("Third"), "ru")

                assertEquals(id, importer.import(revised.uri) { options ->
                    val candidate = options.single()
                    assertTrue(candidate.matchedUuid)
                    assertEquals(3, candidate.oldCount)
                    assertEquals(2, candidate.newCount)
                    assertEquals(0, candidate.appendedCount)
                    LocalUpdateChoice(candidate.id, overwrite = true)
                })
                val novel = source.parseNovel(id)
                val edited = novel.chapters[1].path
                assertEquals("Revised", novel.name)
                assertEquals("Revised summary", novel.summary)
                assertEquals(chapter(3), novel.chapters[0].path)
                assertNotEquals(chapter(2), edited)
                assertTrue(source.parseChapter(edited).contains("Second edited"))
                assertFalse(File(dir, "chapter-1.html").exists())
                assertFalse(File(dir, "chapter-2.html").exists())
                assertTrue(runCatching { source.parseChapter(chapter(1)) }.isFailure)
                assertEquals(setOf(chapter(3), edited), state.library.state.value.read[key])
                assertEquals(edited, state.library.state.value.progress[key]?.chapterPath)
                assertEquals(setOf(chapterKey(3), BookmarkRepository.key(plugin, id, edited)), state.bookmarks.state.value)
                assertEquals(ReadPosition(3, 20), state.positions.get(plugin, id, chapter(3)))
                assertEquals(ReadPosition(0, 3000), state.positions.get(plugin, id, "${chapter(3)}|web-render"))
                assertNull(state.positions.get(plugin, id, chapter(2)))
                assertNull(state.positions.get(plugin, id, edited))
                assertEquals(edited, state.history.state.value.single().chapterPath)
                assertEquals(42L, state.history.state.value.single().time)
                assertEquals(60_000L, state.stats.entries.value[key]?.millis)
                assertEquals(setOf(chapter(1), chapter(3), edited), state.stats.entries.value[key]?.completedChapters)
                assertNull(state.translations.get(chapterKey(2)))
                assertNotNull(state.translations.get(chapterKey(3)))
                assertTrue(layout.withOriginals { it.names().isEmpty() })
                BackupContents.validateBook(dir)

                // Manual replacement accepts a different UUID, but does not guess changed chapter identities.
                val manual = epub("manual.epub", "Manual", "987e6543-e21b-43d2-a123-426614174001", listOf("c" to "Third"))
                assertEquals(id, importer.import(manual.uri, targetId = id) { options ->
                    assertFalse(options.single().matchedUuid)
                    LocalUpdateChoice(options.single().id, overwrite = true)
                })
                assertEquals(listOf(chapter(3)), source.parseNovel(id).chapters.map { it.path })
                assertEquals(60_000L, state.stats.entries.value[key]?.millis)
                assertEquals(3, state.stats.entries.value[key]?.completedChapters?.size)
                assertEquals(1, state.library.state.value.items.size)
                assertEquals(id, importer.import(manual.uri))
                assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.endsWith(".import") })
            } finally { reset() }
        }
    }

    @Test fun replacementRecoveryFinishesAlreadyPublishedRevision() = runBlocking {
        isolated { context, _, importer, state ->
            val id = UUID.randomUUID().toString()
            val root = LocalNovelSource.root(context).apply { mkdirs() }
            val old = File(root, id).apply { mkdirs() }
            val incomingId = UUID.randomUUID().toString()
            val staging = File(root, ".$incomingId").apply { mkdirs() }
            fun metadata(dir: File, title: String, chapters: List<String>) {
                File(dir, "novel.json").writeText(JSONObject().put("title", title).put("chapters", JSONArray(chapters))
                    .put("originalRetained", false).toString())
            }
            metadata(old, "Before", listOf("A", "B"))
            File(old, "chapter-1.html").writeText("<p>A</p>")
            File(old, "chapter-2.html").writeText("<p>B</p>")
            metadata(staging, "After", listOf("B"))
            File(staging, "chapter-1.html").writeText("<p>B</p>")
            val plugin = LocalNovelSource.ID
            val key = libraryKey(plugin, id)
            state.library.add(LibraryItem(plugin, id, "Before", null, emptyMap(), 2, 1L))
            state.library.markRead(plugin, id, "$id/2", "B")
            state.stats.add(key, "Before", 15_000L)
            val revision = UUID.randomUUID().toString()
            val plan = LocalBookReplacement.prepare(old, staging, incomingId, revision) {}
            val journal = File(File(context.noBackupFilesDir, "local_imports"), "$revision.json")
            writeAtomic(journal, JSONObject().put("v", 1).put("id", id).put("staging", staging.name)
                .put("temporary", "novel-$revision.import").put("phase", "replace").put("replacement", plan).toString())
            LocalBookReplacement.publish(old, staging, plan)
            // Simulate process interruption after the metadata switch, before repository reconciliation.
            importer.recoverImports()
            importer.recoverImports()
            assertFalse(journal.exists())
            assertFalse(staging.exists())
            assertFalse(File(old, "chapter-1.html").exists())
            assertEquals(listOf("$id/2"), LocalNovelSource(context).parseNovel(id).chapters.map { it.path })
            assertEquals(setOf("$id/2"), state.library.state.value.read[key])
            assertEquals(15_000L, state.stats.entries.value[key]?.millis)

            // Recover an append after publication without touching the old chapter or reading state.
            val nextId = UUID.randomUUID().toString()
            val nextStaging = File(root, ".$nextId").apply { mkdirs() }
            metadata(nextStaging, "Ignored title", listOf("B", "C"))
            File(nextStaging, "chapter-1.html").writeText("<p>B</p>")
            File(nextStaging, "chapter-2.html").writeText("<p>C</p>")
            val previousHtml = File(old, "chapter-2.html").readText()
            val appendRevision = UUID.randomUUID().toString()
            val appendPlan = LocalBookReplacement.prepare(old, nextStaging, nextId, appendRevision, overwrite = false) {}
            val appendJournal = File(File(context.noBackupFilesDir, "local_imports"), "$appendRevision.json")
            writeAtomic(appendJournal, JSONObject().put("v", 1).put("id", id).put("staging", nextStaging.name)
                .put("temporary", "novel-$appendRevision.import").put("phase", "replace").put("replacement", appendPlan).toString())
            LocalBookReplacement.publish(old, nextStaging, appendPlan)
            importer.recoverImports()
            importer.recoverImports()
            assertFalse(appendJournal.exists())
            assertFalse(nextStaging.exists())
            assertEquals(previousHtml, File(old, "chapter-2.html").readText())
            val novel = LocalNovelSource(context).parseNovel(id)
            assertEquals("After", novel.name)
            assertEquals(2, novel.chapters.size)
            assertEquals("$id/2", novel.chapters.first().path)
            assertEquals(setOf("$id/2"), state.library.state.value.read[key])
            assertEquals(15_000L, state.stats.entries.value[key]?.millis)
        }
    }

    @Test fun legacyEpubUsesContentIdentityNotFilename() = runBlocking {
        isolated { context, layout, importer, state ->
            val bytes = "first epub".toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            val id = UUID.nameUUIDFromBytes(hash).toString()
            val directory = File(LocalNovelSource.root(context), id).apply { mkdirs() }
            File(directory, "novel.json").writeText(JSONObject().put("title", "Book").put("chapters", JSONArray(listOf("One"))).toString())
            File(directory, "chapter-1.html").writeText("<p>Text</p>")
            layout.withOriginals { st ->
                st.writeNew("book.epub") { it.write(bytes) }
                st.writeNew("unrelated.epub") { it.write("different".toByteArray()) }
            }
            importer.deleteBook(id, removeRelated = {})
            assertFalse(directory.exists())
            layout.withOriginals { st ->
                assertFalse(st.exists("book.epub"))
                assertTrue(st.exists("unrelated.epub"))
            }
        }
    }

    @Test fun sharedFb2CopySurvivesFirstDeletionAndUserFileSurvivesBoth() = runBlocking {
        isolated { context, layout, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val source = DocumentFile.fromTreeUri(context, tree)!!.createFile("application/octet-stream", "book.fb2")!!
                val xml = """<FictionBook><description><title-info><book-title>Book</book-title></title-info></description><body><section><p>Text</p></section></body></FictionBook>"""
                context.contentResolver.openOutputStream(source.uri, "rwt")!!.use { it.write(xml.toByteArray()) }
                val first = importer.import(source.uri)
                assertEquals(first, importer.import(source.uri) { error("Identical FB2 must reopen") })
                // Different archive bytes simulate separate historical imports with identical content.
                context.contentResolver.openOutputStream(source.uri, "rwt")!!.use { it.write((xml + "\n").toByteArray()) }
                val second = importer.import(source.uri) { error("Missing UUID must not offer an update") }
                assertNotEquals(first, second)
                val original = "book.fb2"
                val hash = xml.byteInputStream().sha256()
                layout.withOriginals { it.writeNew(original) { out -> out.write(xml.toByteArray()) } }
                for (id in listOf(first, second)) {
                    val metadata = File(LocalNovelSource.root(context), "$id/novel.json")
                    val data = JSONObject(metadata.readText())
                    data.remove("originalRetained")
                    metadata.writeText(data.put("originalName", original).put("originalHash", hash).toString())
                }
                // A new self-contained FB2 with the same content must not keep the legacy archive alive.
                context.contentResolver.openOutputStream(source.uri, "rwt")!!.use { it.write((xml + "\n\n").toByteArray()) }
                val third = importer.import(source.uri) { error("Missing UUID must not offer an update") }
                context.contentResolver.openOutputStream(source.uri, "rwt")!!.use { it.write(xml.toByteArray()) }
                assertEquals(xml, context.contentResolver.openInputStream(source.uri)!!.bufferedReader().use { it.readText() })
                importer.deleteBook(first, removeRelated = {})
                assertTrue(layout.withOriginals { it.exists(original) })
                assertTrue(File(LocalNovelSource.root(context), second).isDirectory)
                importer.deleteBook(second, removeRelated = {})
                assertFalse(layout.withOriginals { it.exists(original) })
                assertTrue(LocalNovelSource(context).parseChapter("$third/1").contains("Text"))
                importer.deleteBook(third, removeRelated = {})
                assertEquals(xml, context.contentResolver.openInputStream(source.uri)!!.bufferedReader().use { it.readText() })
            } finally { reset() }
        }
    }

    @Test fun newImportsKeepOnlyProcessedContentAndNeverRemoveUserFile() = runBlocking {
        isolated { context, layout, importer, state ->
            val authority = "dev.sakura.app.test.documents"
            val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
            fun reset() = DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUri(authority, "__reset__"))
            reset()
            try {
                val docs = DocumentFile.fromTreeUri(context, tree)!!
                val epub = ByteArrayOutputStream().also { bytes ->
                    ZipOutputStream(bytes).use { zip ->
                        val entries = mapOf(
                            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""",
                            "book.opf" to """<package><metadata><title>EPUB Book</title></metadata><manifest><item id="c" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c"/></spine></package>""",
                            "chapter.xhtml" to """<html><body><h1>One</h1><p>Chapter text</p></body></html>""",
                        )
                        for ((name, value) in entries) {
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(value.toByteArray())
                            zip.closeEntry()
                        }
                    }
                }.toByteArray()
                val fb2 = """<FictionBook><description><title-info><book-title>FB2 Book</book-title></title-info></description><body><section><p>Chapter text</p></section></body></FictionBook>""".toByteArray()
                for ((name, bytes) in listOf("book.epub" to epub, "book.fb2" to fb2)) {
                    // Simulate an unrelated older archive with identical content. It must not be claimed or deleted.
                    layout.withOriginals { it.writeNew(name) { out -> out.write(bytes) } }
                    val source = docs.createFile("application/octet-stream", name)!!
                    context.contentResolver.openOutputStream(source.uri)!!.use { it.write(bytes) }
                    val id = importer.import(source.uri)
                    val book = File(LocalNovelSource.root(context), id)
                    val metadata = JSONObject(File(book, "novel.json").readText())
                    assertEquals(false, metadata.get("originalRetained"))
                    assertFalse(metadata.has("originalName"))
                    assertFalse(metadata.has("originalHash"))
                    assertTrue(LocalNovelSource(context).parseChapter("$id/1").contains("Chapter text"))
                    if (name.endsWith(".epub")) {
                        assertEquals(id, importer.import(source.uri))
                    }
                    assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.endsWith(".import") })
                    assertFalse(File(book, "_import").exists())
                    assertEquals(setOf(name), layout.withOriginals { it.names().toSet() })
                    importer.deleteBook(id, removeRelated = {})
                    assertFalse(book.exists())
                    assertArrayEquals(bytes, layout.withOriginals { it.input(name).use { stream -> stream.readBytes() } })
                    assertArrayEquals(bytes, context.contentResolver.openInputStream(source.uri)!!.use { it.readBytes() })
                    layout.withOriginals { it.delete(name) }
                    // A clean import of the same file does not create an archive at all.
                    val cleanId = importer.import(source.uri)
                    assertTrue(layout.withOriginals { it.names().isEmpty() })
                    // Reading no longer requires access to the selected document.
                    assertTrue(source.delete())
                    assertTrue(LocalNovelSource(context).parseChapter("$cleanId/1").contains("Chapter text"))
                    importer.deleteBook(cleanId, removeRelated = {})
                    assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.endsWith(".import") })
                }
                val malformed = docs.createFile("application/octet-stream", "invalid.epub")!!
                context.contentResolver.openOutputStream(malformed.uri)!!.use { it.write(byteArrayOf(0x50, 0x4b, 0, 0)) }
                assertTrue(runCatching { importer.import(malformed.uri) }.isFailure)
                assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.endsWith(".import") })
                assertTrue(LocalNovelSource.root(context).listFiles().orEmpty().isEmpty())
                assertTrue(layout.withOriginals { it.names().isEmpty() })
            } finally { reset() }
        }
    }
}
