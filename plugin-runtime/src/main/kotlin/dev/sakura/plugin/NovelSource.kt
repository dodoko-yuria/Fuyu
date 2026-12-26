package dev.sakura.plugin

import java.io.File

/** Reader-facing source contract. The QuickJS plugin lifecycle and catalog remain unchanged. */
interface NovelSource {
    val meta: PluginMeta
    suspend fun parseNovel(path: String): NovelDetails
    suspend fun parsePage(novelPath: String, page: String): List<ChapterItem>
    suspend fun parseChapter(path: String): String
    suspend fun resolveUrl(path: String, isNovel: Boolean): String
    fun localImage(url: String): File? = null
}
