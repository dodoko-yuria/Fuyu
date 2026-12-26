package dev.sakura.app.data

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.xmlpull.v1.XmlPullParser
import java.io.File

internal object BackupValidation {
    fun json(name: String, text: String): Any {
        val parser = JSONTokener(text)
        val root = parser.nextValue()
        require(parser.nextClean() == 0.toChar())
        when (name) {
            "library.json" -> (root as JSONObject).apply {
                if (has("items")) getJSONArray("items").objects { entry ->
                    entry.string("pluginId")
                    entry.string("path")
                    entry.optionalStrings("name", "cover", "status")
                    entry.optionalNumbers("count", "added")
                    entry.headers("headers")
                }
                if (has("read")) getJSONObject("read").values { (it as JSONArray).strings() }
                if (has("progress")) getJSONObject("progress").values {
                    (it as JSONObject).optionalStrings("c", "n")
                    it.optionalNumbers("t")
                }
            }
            "history.json" -> (root as JSONArray).objects {
                it.string("pid")
                it.string("path")
                it.optionalStrings("name", "cover", "cp", "cn")
                it.optionalNumbers("count", "t")
                it.headers("h")
            }
            "positions.json" -> (root as JSONObject).values {
                val entry = it as JSONArray
                require(entry.length() >= 3)
                for (i in 0..2) require(entry.get(i) is Number)
            }
            "bookmarks.json" -> (root as JSONArray).strings()
            "overrides.json" -> (root as JSONObject).values {
                (it as JSONObject).optionalStrings("t", "c", "a", "s", "st")
                if (!it.isNull("c")) require(OwnedResources.validBackupReference(it.getString("c"), "covers"))
                if (!it.isNull("g")) it.getJSONArray("g").strings()
            }
            "categories.json" -> (root as JSONObject).apply {
                if (has("c")) getJSONArray("c").objects {
                    it.string("i"); it.string("n")
                    if (!it.isNull("sort")) require(it.get("sort") is Int && it.getInt("sort") in 0..3)
                    if (it.has("tracking")) require(it.get("tracking") is Boolean)
                }
                for (field in listOf("a", "p")) {
                    if (has(field)) getJSONObject(field).values { (it as JSONArray).strings() }
                }
                if (has("hidden")) getJSONArray("hidden").strings()
            }
            "reading_stats.json" -> (root as JSONObject).values {
                (it as JSONObject).optionalStrings("title")
                it.optionalNumbers("millis")
                if (it.has("days")) it.getJSONObject("days").values { day -> require(day is Number) }
                if (it.has("completedChapters")) it.getJSONArray("completedChapters").strings()
            }
            "operation_history.json" -> (root as JSONArray).objects {
                it.string("key")
                require(it.get("time") is Number)
                if (it.has("translated")) require(it.get("translated") is Boolean)
            }
            "library_updates.json" -> (root as JSONArray).objects {
                it.string("p")
                it.string("n")
                require(it.get("c") is Number && it.get("t") is Number)
            }
        }
        return root
    }

    private fun JSONObject.string(key: String) { require(get(key) is String) }
    private fun JSONObject.optionalStrings(vararg keys: String) {
        for (key in keys) if (!isNull(key)) string(key)
    }
    private fun JSONObject.optionalNumbers(vararg keys: String) {
        for (key in keys) if (has(key)) require(get(key) is Number)
    }
    private inline fun JSONObject.values(check: (Any) -> Unit) {
        for (key in keys()) check(get(key))
    }
    private inline fun JSONArray.objects(check: (JSONObject) -> Unit) {
        for (i in 0 until length()) check(getJSONObject(i))
    }
    private fun JSONArray.strings() {
        for (i in 0 until length()) require(get(i) is String)
    }
    private fun JSONObject.headers(key: String) {
        if (has(key)) getJSONObject(key).values { require(it is String) }
    }

    fun preferences(file: File) {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        val expected = preferenceTypes[file.nameWithoutExtension].orEmpty()
        val seen = hashSetOf<String>()
        file.inputStream().use { input ->
            parser.setInput(input, null)
            var foundMap = false
            var inSet = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                require(event != XmlPullParser.DOCDECL)
                if (event == XmlPullParser.START_TAG) {
                    when (parser.depth) {
                        1 -> {
                            require(!foundMap && parser.name == "map")
                            foundMap = true
                        }
                        2 -> {
                            val key = requireNotNull(parser.getAttributeValue(null, "name"))
                            val tag = parser.name
                            require(seen.add(key))
                            if (file.nameWithoutExtension == "sakura_network") require(key in PreferenceXml.networkKeys)
                            val type = expected[key] ?: "string".takeIf {
                                file.nameWithoutExtension == "sakura_novel_prefs" && key.startsWith("tr:")
                            }
                            if (file.nameWithoutExtension == "sakura_translate_profiles" && key.startsWith("novel:")) require(tag == "string")
                            require(type == null || type == tag)
                            val value = parser.getAttributeValue(null, "value")
                            when (tag) {
                                "set" -> inSet = true
                                "string" -> validatePreferenceValue(file.nameWithoutExtension, key, parser.nextText())
                                "int", "long", "float", "boolean" -> {
                                    require(when (tag) {
                                        "int" -> value?.toIntOrNull() != null
                                        "long" -> value?.toLongOrNull() != null
                                        "float" -> value?.toFloatOrNull()?.isFinite() == true
                                        else -> value == "true" || value == "false"
                                    })
                                    require(parser.nextText().isBlank())
                                }
                                else -> error("Invalid preference type")
                            }
                        }
                        3 -> {
                            require(inSet && parser.name == "string")
                            parser.nextText()
                        }
                        else -> error("Invalid preference nesting")
                    }
                }
                if (event == XmlPullParser.END_TAG && parser.depth == 2) inSet = false
                if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT) require(parser.text.isBlank())
                event = parser.nextToken()
            }
            require(foundMap)
        }
    }

    private fun validatePreferenceValue(preferences: String, key: String, value: String) {
        if (preferences == "sakura_translate_profiles" && key.startsWith("novel:")) {
            TranslationOptionsValidation.check(JSONObject(value))
        }
        if (preferences == "sakura_network") when (key) {
            "downloads" -> require(value in setOf("ask", "always", "wifi"))
            "dohProvider" -> require(dev.sakura.plugin.SourceDns.entries.any { it.id == value })
        }
        when (preferences to key) {
            "sakura_reader" to "fontId" -> require(value == ReaderPrefs.FONT_SERIF || value == ReaderPrefs.FONT_SANS || OwnedResources.validBackupReference(value, "fonts"))
            "sakura_repos" to "urls" -> JSONArray(value).strings()
            "sakura_reader" to "fonts" -> JSONArray(value).objects {
                it.string("p"); it.string("n")
                require(OwnedResources.validBackupReference(it.getString("p"), "fonts"))
            }
            "sakura_translation_options" to "settings" -> {
                TranslationOptionsValidation.check(JSONObject(value))
            }
            "sakura_translate_profiles" to "profiles" -> JSONObject(value).values {
                require(it is JSONObject)
                TranslationOptionsValidation.check(it)
            }
            "sakura_translate_profiles" to "assignments" -> JSONObject(value).values { require(it is String) }
            "sakura_translate_profiles" to "tokenUsage" -> JSONObject(value).values { require(it is Number) }
        }
    }

    private fun types(vararg groups: Pair<String, String>): Map<String, String> = buildMap {
        for ((type, keys) in groups) for (key in keys.split(' ')) put(key, type)
    }

    private val preferenceTypes = mapOf(
        "sakura_network" to mapOf("dohProvider" to "string", "downloads" to "string", "cloudflareDns" to "boolean", "preloadUnmetered" to "boolean", "updateUnmetered" to "boolean", "imageProxy" to "boolean", "skipConnection" to "boolean"),
        "sakura_library_updates" to types(
            "int" to "hours", "boolean" to "wifi unmetered charging metadata notifications skipCompleted",
            "set" to "excludedCategories excludedSources",
        ),
        "sakura_recommendations" to types(
            "boolean" to "personal excludeRead excludeLibrary adult seedQueries", "set" to "catalogs genres hidden languages",
        ),
        "sakura_sources" to types("set" to "hiddenLangs pinnedSources"),
        "sakura_repos" to types("string" to "urls"),
        "sakura_ui_language" to types("string" to "language"),
        "sakura_theme" to types(
            "string" to "mode tabOrder startup lastTab", "int" to "accent themeDayHour themeNightHour",
            "boolean" to "materialYou themeSchedule welcomeCompleted",
        ),
        "sakura_novel_prefs" to types(
            "int" to "library_columns library_sort library_filter history_sort history_membership history_read_filter",
            "boolean" to "library_list history_completed history_downloaded",
        ),
        "sakura_reader" to types(
            "string" to "fontId align tapLayout chapterCss chapterJs fonts",
            "float" to "fontSize autoScrollSpeed lineSpacing paragraphGap margin readerBrightness letterSpacing",
            "int" to "fontWeight tapZones bgColor textColor",
            "boolean" to "serif indent bold italic shadow volumeScroll keepAwake lockOrientation customTapZones pagedReader preloadNext webReader enhancedNative",
        ),
        "sakura_translation_options" to types("string" to "settings"),
        "sakura_translate_profiles" to types("string" to "profiles assignments tokenUsage"),
    )
}
