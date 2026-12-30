// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** Small disk thumbnails are generated from the original page near the saved position. */
internal class BookmarkThumbnails(context: Context) {
    private val dir = File(context.cacheDir, "bookmark_thumbnails")
    private val slots = Semaphore(2)
    suspend fun load(repo: MangaRepository, mark: MangaBookmark): File? = withContext(Dispatchers.IO) {
        if (mark.pageIndex == null) return@withContext null
        slots.withPermit {
            val target = File(dir, "${mangaKey(mark.key, mark.offset, mark.createdAt)}.jpg")
            if (target.isFile && target.length() > 0) return@withPermit target
            try {
                val manga = repo.restore(mark.entry) ?: return@withPermit null
                val chapter = repo.details(manga).chapters.orEmpty().find { it.id == mark.chapterId } ?: return@withPermit null
                val pages = repo.pages(chapter)
                val index = bookmarkPageIndex(mark, pages.map { it.id }) ?: return@withPermit null
                val source = repo.pageCache.load(chapter, pages[index], DownloadSlots()).file
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(source.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withPermit null
                val width = bounds.outWidth
                val height = bounds.outHeight
                val cropHeight = minOf(height.toLong(), (width * 1.5).toLong()).toInt().coerceAtLeast(1)
                val top = (height * mark.offset).toInt().coerceIn(0, (height - cropHeight).coerceAtLeast(0))
                val sample = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (width / inSampleSize > 320 || cropHeight / inSampleSize > 480) inSampleSize *= 2
                }
                @Suppress("DEPRECATION")
                val bitmap = if (height > width * 2L) {
                    val decoder = BitmapRegionDecoder.newInstance(source.path, false) ?: return@withPermit null
                    try { decoder.decodeRegion(Rect(0, top, width, top + cropHeight), sample) }
                    finally { decoder.recycle() }
                } else BitmapFactory.decodeFile(source.path, sample)
                if (bitmap == null) return@withPermit null
                check(dir.exists() || dir.mkdirs())
                val temp = File.createTempFile("thumb-", ".tmp", dir)
                try {
                    temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
                    check(temp.renameTo(target))
                } finally { bitmap.recycle(); temp.delete() }
                dir.listFiles().orEmpty().filter { it.extension == "jpg" }.sortedByDescending { it.lastModified() }
                    .drop(150).forEach { it.delete() }
                target
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }
}
