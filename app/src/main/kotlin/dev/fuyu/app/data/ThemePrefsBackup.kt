// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.data

import android.os.Build
import org.json.JSONObject

/** Validate and migrate stored theme settings before restoring them. */
internal fun restoreThemeSettings(input: JSONObject, sdk: Int = Build.VERSION.SDK_INT): Map<String, Any> {
    val accent = input.optInt("accent", DEFAULT_ACCENT)
    val material = input.optBoolean("materialYou", true)
    val palette = ThemePalette.restore(input.optString("palette").takeIf { it.isNotBlank() }, material, accent,
        sdk, input.optInt("paletteVersion", 0) < 2)
    val mode = input.optString("mode", THEME_SYSTEM).takeIf { it in setOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK, THEME_AMOLED) }
        ?: THEME_SYSTEM
    val tabs = setOf("history", "library", "feed", "plugins", "settings")
    val order = input.optString("tabOrder").split(',').takeIf { it.size == tabs.size && it.toSet() == tabs }
    val start = input.optString("startup", "history").takeIf { it in tabs || it == "last" } ?: "history"
    return buildMap {
        put("mode", mode)
        put("accent", accent)
        put("palette", palette.id)
        put("paletteVersion", 2)
        put("materialYou", palette == ThemePalette.DYNAMIC)
        put("themeSchedule", input.optBoolean("themeSchedule", false))
        put("themeDayHour", input.optInt("themeDayHour", 7).coerceIn(0, 23))
        put("themeNightHour", input.optInt("themeNightHour", 20).coerceIn(0, 23))
        put("startup", start)
        order?.let { put("tabOrder", it.joinToString(",")) }
        input.optString("lastTab").takeIf { it in tabs }?.let { put("lastTab", it) }
    }
}
