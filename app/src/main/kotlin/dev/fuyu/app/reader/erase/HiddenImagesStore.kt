// SPDX-License-Identifier: GPL-3.0-only
// Fuyu storage and decoding adapter for Kotatsu-Redo's local image matcher.
package dev.fuyu.app.reader.erase

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.LinkedHashMap

internal data class HiddenImageRecord(val id: Long, val pageKey: String, val digest: String,
    val region: SourceRegion, val repeat: HiddenImageRule?, val title: String)

internal fun SourceRegion.clamped(width: Int, height: Int): SourceRegion? {
    if (width <= 0 || height <= 0) return null
    val l = left.coerceIn(0, width - 1); val t = top.coerceIn(0, height - 1)
    val r = right.coerceIn(l + 1, width); val b = bottom.coerceIn(t + 1, height)
    return SourceRegion(l, t, r, b)
}

/** Full-width bands remove rows. All other selections remain patches in source coordinates. */
internal fun pageMask(width: Int, height: Int, regions: List<SourceRegion>): PageMask? {
    val valid = regions.mapNotNull { it.clamped(width, height) }
    if (valid.isEmpty()) return null
    val bands = valid.filter { it.left == 0 && it.right == width }.sortedBy { it.top }
    val merged = ArrayList<SourceRegion>()
    for (band in bands) {
        val last = merged.lastOrNull()
        if (last != null && band.top <= last.bottom) merged[merged.lastIndex] = last.copy(bottom = maxOf(last.bottom, band.bottom))
        else merged += band
    }
    return PageMask(width, height, merged, valid.filterNot { it.left == 0 && it.right == width })
}

@Suppress("DEPRECATION")
internal fun decodeReaderRegion(file: File, region: SourceRegion, maxSide: Int): Bitmap? {
    val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false) ?: return null
    return try {
        var sample = 1
        while (region.width.toLong() / sample > maxSide || region.height.toLong() / sample > maxSide) sample *= 2
        decoder.decodeRegion(Rect(region.left, region.top, region.right, region.bottom),
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
    } finally { decoder.recycle() }
}

internal fun readerLuma(file: File, width: Int, height: Int): PageLuma? {
    if (width <= 0 || height <= 0) return null
    var sample = 1
    while (width.toLong() / sample > 640 || height.toLong() / sample > 8000 ||
        (width.toLong() / sample).coerceAtLeast(1) * (height.toLong() / sample).coerceAtLeast(1) > 5_120_000L) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
        inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
    }) ?: return null
    return try {
        val builder = DetailedPageBuilder(bitmap.width, bitmap.height, width, height, sample)
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) { bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1); builder.addRow(row) }
        builder.build()
    } finally { bitmap.recycle() }
}

internal class HiddenImagesStore private constructor(context: Context) {
    private val prefs = context.applicationContext.roomPreferences("reader_hidden_images")
    private val thumbs = File(context.applicationContext.filesDir, "reader_hidden_thumbnails")
    private fun bytes(value: String?): ByteArray? = value?.takeIf { it.isNotEmpty() }?.let {
        runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
    }
    private fun encoded(value: ByteArray?) = value?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
    private fun load(): List<HiddenImageRecord> = runCatching {
        val array = JSONArray(prefs.getString("rules", "[]"))
        (0 until array.length()).mapNotNull { i -> runCatching {
            val o = array.getJSONObject(i); val id = o.getLong("id")
            val region = SourceRegion(o.getInt("l"), o.getInt("t"), o.getInt("r"), o.getInt("b"))
            val rule = if (!o.optBoolean("repeat")) null else HiddenImageRule(id,
                ImageFingerprint(o.getLong("hx"), o.getLong("hy"), o.getInt("mean")), o.getDouble("aspect").toFloat(),
                o.getDouble("xs").toFloat(), o.getDouble("xe").toFloat(), bytes(o.optString("signature")),
                padTop = o.optDouble("pt", 0.0).toFloat(), padBottom = o.optDouble("pb", 0.0).toFloat(),
                removesRows = o.optBoolean("rows"), colour = bytes(o.optString("colour")), keypoints = bytes(o.optString("points")))
            HiddenImageRecord(id, o.getString("page"), o.getString("digest"), region, rule, o.optString("title"))
        }.getOrNull() }
    }.getOrDefault(emptyList())
    private val _records = MutableStateFlow(load())
    val records = _records.asStateFlow()
    private val scanSlots = Semaphore(1)
    private val cache = object : LinkedHashMap<String, PageMask?>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageMask?>?) = size > 256
    }
    private val digests = object : LinkedHashMap<String, String>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 256
    }
    private fun digest(file: File): String {
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        synchronized(digests) { digests[key]?.let { return it } }
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(32 * 1024); while (true) {
            val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n)
        } }
        val result = md.digest().joinToString("") { "%02x".format(it) }
        synchronized(digests) { digests[key] = result }
        return result
    }
    private fun save(records: List<HiddenImageRecord>) {
        val a = JSONArray()
        for (r in records) {
            val o = JSONObject().put("id", r.id).put("page", r.pageKey).put("digest", r.digest).put("title", r.title)
                .put("l", r.region.left).put("t", r.region.top).put("r", r.region.right).put("b", r.region.bottom)
            r.repeat?.let { rule ->
                o.put("repeat", true).put("hx", rule.fingerprint.horizontal).put("hy", rule.fingerprint.vertical)
                    .put("mean", rule.fingerprint.mean).put("aspect", rule.aspect.toDouble())
                    .put("xs", rule.xStart.toDouble()).put("xe", rule.xEnd.toDouble())
                    .put("signature", encoded(rule.signature)).put("colour", encoded(rule.colour))
                    .put("points", encoded(rule.keypoints)).put("pt", rule.padTop.toDouble())
                    .put("pb", rule.padBottom.toDouble()).put("rows", rule.removesRows)
            }
            a.put(o)
        }
        check(prefs.edit().putString("rules", a.toString()).commit())
        synchronized(cache) { cache.clear() }
        _records.value = records
    }
    fun thumbnail(id: Long) = File(thumbs, "$id.jpg")
    suspend fun add(file: File, width: Int, height: Int, pageKey: String, title: String, selection: SourceRegion,
        repeat: Boolean): Boolean = withContext(Dispatchers.IO) {
        val region = selection.clamped(width, height) ?: return@withContext false
        val luma = readerLuma(file, width, height) ?: return@withContext false
        val shape = if (repeat) EraseProposer.describe(luma, region) else null
        val id = synchronized(this@HiddenImagesStore) { maxOf(System.currentTimeMillis(), (_records.value.maxOfOrNull { it.id } ?: 0L) + 1) }
        val rule = if (shape?.isRecognisable == true && shape.fingerprint != null) {
            val content = shape.content
            val bmp = decodeReaderRegion(file, content, 1600)
            val points = bmp?.let { image -> try {
                val row = IntArray(image.width)
                RuleDetail.ofRows(image.width, image.height, content.width, content.height) { y ->
                    image.getPixels(row, 0, image.width, 0, y, image.width, 1); row
                }.encode()
            } finally { image.recycle() } }
            HiddenImageRule(id, shape.fingerprint, shape.aspect, shape.xStart, shape.xEnd, shape.signature,
                padTop = shape.padTop, padBottom = shape.padBottom, removesRows = shape.removesRows,
                colour = shape.colour, keypoints = points)
        } else null
        val record = HiddenImageRecord(id, pageKey, digest(file), region, rule, title)
        decodeReaderRegion(file, region, 256)?.let { image -> try {
            thumbs.mkdirs(); thumbnail(id).outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } finally { image.recycle() } }
        synchronized(this@HiddenImagesStore) { save(_records.value + record) }
        !repeat || rule != null
    }
    suspend fun remove(id: Long) = withContext(Dispatchers.IO) {
        synchronized(this@HiddenImagesStore) { save(_records.value.filterNot { it.id == id }); thumbnail(id).delete() }
    }
    suspend fun scan(file: File, width: Int, height: Int, pageKey: String, records: List<HiddenImageRecord>): PageMask? {
        if (records.isEmpty()) return null
        return withContext(Dispatchers.Default) { scanSlots.withPermit {
            currentCoroutineContext().ensureActive()
            val hash = digest(file)
            val key = "$hash:$pageKey:${HiddenImageMatcher.VERSION}:${records.joinToString(",") { it.id.toString() }}"
            synchronized(cache) { if (cache.containsKey(key)) return@withPermit cache[key] }
            val local = records.filter { it.pageKey == pageKey && it.digest == hash }.map { it.region }
            val rules = records.filter { it.pageKey != pageKey || it.digest != hash }.mapNotNull { it.repeat }
            val found = if (rules.isEmpty()) emptyList() else {
                val luma = readerLuma(file, width, height) ?: return@withPermit pageMask(width, height, local)
                when (val result = HiddenImageMatcher.resolve(luma, rules)) {
                    is PageResolution.Hidden -> listOf(SourceRegion(0, 0, width, height))
                    is PageResolution.Masked -> result.mask.bands + result.mask.patches
                    PageResolution.Visible -> emptyList()
                }
            }
            pageMask(width, height, local + found).also { synchronized(cache) { cache[key] = it } }
        } }
    }
    companion object {
        @Volatile private var instance: HiddenImagesStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: HiddenImagesStore(context).also { instance = it }
        }
    }
}
