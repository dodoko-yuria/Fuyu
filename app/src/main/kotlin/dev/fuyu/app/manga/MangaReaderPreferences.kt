// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class ReaderTap { MENU, SHOW_MENU, PREVIOUS, NEXT, PREVIOUS_CHAPTER, NEXT_CHAPTER, NONE }
internal enum class NetworkPolicy { ASK, ALWAYS, UNMETERED, NEVER }
internal enum class ReaderOrientation { SYSTEM, PORTRAIT, LANDSCAPE, LOCK_CURRENT }
internal fun readerOrientation(saved: String?, legacyLock: Boolean): ReaderOrientation =
    ReaderOrientation.entries.find { it.name == saved } ?: if (legacyLock) ReaderOrientation.LOCK_CURRENT else ReaderOrientation.SYSTEM

internal data class ReaderPreferences(
    val volume: Boolean = false, val awake: Boolean = false, val lockOrientation: Boolean = false,
    val brightness: Float = -1f, val customZones: Boolean = false,
    val zones: List<ReaderTap> = defaultTapZones(),
    val preload: NetworkPolicy = NetworkPolicy.ALWAYS, val downloads: NetworkPolicy = NetworkPolicy.ASK,
    val autoSpeed: Float = 60f, val updateHours: Int = 0, val updateWifi: Boolean = true,
    val updateUnmetered: Boolean = false, val updateCharging: Boolean = false,
    val updateNotifications: Boolean = true, val skipRead: Boolean = true, val updateMetadata: Boolean = true,
    val excludedSources: Set<String> = emptySet(), val excludedCategories: Set<String> = emptySet(),
    val skipCompleted: Boolean = false,
    val autoDownload: Boolean = false, val autoUnmetered: Boolean = true,
    val autoMinFreeMb: Int = 1024, val autoSources: Set<String> = emptySet(), val autoCategories: Set<String> = emptySet(),
    val volumeInverted: Boolean = false,
    val autoCleanup: Boolean = false, val cleanupKeep: Int = 3,
    val orientation: ReaderOrientation = readerOrientation(null, lockOrientation),
    val adaptivePace: Boolean = false,
    val manualWebtoon: Boolean = false, val eink: Boolean = false,
    val einkWhite: Boolean = true, val einkDuration: Int = 150, val einkInterval: Int = 1,
)

internal fun defaultTapZones(): List<ReaderTap> = List(9) { index ->
    when (index % 3) { 0 -> ReaderTap.PREVIOUS; 1 -> ReaderTap.MENU; else -> ReaderTap.NEXT }
}

internal fun tapZone(x: Float, y: Float): Int =
    (y.coerceIn(0f, .9999f) * 3).toInt() * 3 + (x.coerceIn(0f, .9999f) * 3).toInt()

internal class MangaReaderPreferences(context: Context) {
    private val prefs = context.roomPreferences("fuyu_reader_preferences")
    fun get(): ReaderPreferences = runCatching {
        val o = JSONObject(prefs.getString("settings", "{}") ?: "{}")
        fun set(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).mapTo(hashSetOf()) { a.getString(it) } }.orEmpty()
        val zones = o.optJSONArray("zones")?.let { a ->
            (0 until 9).map { i -> ReaderTap.entries.find { it.name == a.optString(i) } ?: defaultTapZones()[i] }
        } ?: defaultTapZones()
        ReaderPreferences(o.optBoolean("volume"), o.optBoolean("awake"), o.optBoolean("lock"),
            o.optDouble("brightness", -1.0).toFloat().coerceIn(-1f, 1f), o.optBoolean("custom"), zones,
            NetworkPolicy.entries.find { it.name == o.optString("preload") } ?: NetworkPolicy.ALWAYS,
            NetworkPolicy.entries.find { it.name == o.optString("downloads") } ?: NetworkPolicy.ASK,
            o.optDouble("speed", 60.0).toFloat().coerceIn(10f, 300f), o.optInt("hours").coerceIn(-1, 720),
            o.optBoolean("wifi", true), o.optBoolean("unmetered"), o.optBoolean("charging"),
            o.optBoolean("notifications", true), o.optBoolean("skipRead", true), o.optBoolean("metadata", true),
            set("excludedSources"), set("excludedCategories"), o.optBoolean("skipCompleted", false),
            o.optBoolean("autoDownload"), o.optBoolean("autoUnmetered", true),
            o.optInt("autoMinFreeMb", 1024).coerceIn(100, 10240), set("autoSources"), set("autoCategories"), o.optBoolean("volumeInverted"), o.optBoolean("autoCleanup"), o.optInt("cleanupKeep", 3).coerceIn(0, 1000),
            readerOrientation(o.optString("orientation"), o.optBoolean("lock")),
            o.optBoolean("adaptivePace"), o.optBoolean("manualWebtoon"),
            o.optBoolean("eink"), o.optBoolean("einkWhite", true),
            o.optInt("einkDuration", 150).coerceIn(50, 500), o.optInt("einkInterval", 1).coerceIn(1, 10))
    }.getOrDefault(ReaderPreferences())

    fun save(p: ReaderPreferences) {
        val o = JSONObject().put("volume", p.volume).put("awake", p.awake).put("lock", p.lockOrientation)
            .put("brightness", p.brightness).put("custom", p.customZones).put("zones", JSONArray(p.zones.map { it.name }))
            .put("preload", p.preload.name).put("downloads", p.downloads.name).put("speed", p.autoSpeed)
            .put("hours", p.updateHours).put("wifi", p.updateWifi).put("unmetered", p.updateUnmetered)
            .put("charging", p.updateCharging).put("notifications", p.updateNotifications).put("skipRead", p.skipRead)
            .put("metadata", p.updateMetadata).put("excludedSources", JSONArray(p.excludedSources.toList()))
            .put("excludedCategories", JSONArray(p.excludedCategories.toList())).put("skipCompleted", p.skipCompleted)
            .put("autoDownload", p.autoDownload).put("autoUnmetered", p.autoUnmetered)
            .put("autoMinFreeMb", p.autoMinFreeMb.coerceIn(100, 10240)).put("autoSources", JSONArray(p.autoSources.toList()))
            .put("autoCategories", JSONArray(p.autoCategories.toList())).put("volumeInverted", p.volumeInverted)
            .put("autoCleanup", p.autoCleanup).put("cleanupKeep", p.cleanupKeep.coerceIn(0, 1000))
            .put("orientation", p.orientation.name).put("adaptivePace", p.adaptivePace)
            .put("manualWebtoon", p.manualWebtoon).put("eink", p.eink).put("einkWhite", p.einkWhite)
            .put("einkDuration", p.einkDuration.coerceIn(50, 500)).put("einkInterval", p.einkInterval.coerceIn(1, 10))
        prefs.edit().putString("settings", o.toString()).apply()
    }
}
