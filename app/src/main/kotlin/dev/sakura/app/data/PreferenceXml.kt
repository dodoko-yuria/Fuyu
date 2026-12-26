package dev.sakura.app.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringWriter

/** Preserve Android preference types while rewriting only explicitly approved fields. */
internal object PreferenceXml {
    val networkKeys = setOf("dohProvider", "cloudflareDns", "downloads", "preloadUnmetered", "updateUnmetered", "imageProxy", "skipConnection")
    fun read(file: File): Map<String, Any> {
        val parser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        val result = linkedMapOf<String, Any>()
        file.inputStream().use { input ->
            parser.setInput(input, null)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                require(parser.eventType != XmlPullParser.DOCDECL)
                if (parser.eventType != XmlPullParser.START_TAG || parser.depth != 2) continue
                val key = requireNotNull(parser.getAttributeValue(null, "name"))
                val value = parser.getAttributeValue(null, "value")
                result[key] = when (parser.name) {
                    "string" -> parser.nextText()
                    "int" -> requireNotNull(value).toInt()
                    "long" -> requireNotNull(value).toLong()
                    "float" -> requireNotNull(value).toFloat().also { require(it.isFinite()) }
                    "boolean" -> requireNotNull(value).toBooleanStrict()
                    "set" -> buildSet {
                        while (parser.next() != XmlPullParser.END_TAG || parser.depth != 2) {
                            if (parser.eventType == XmlPullParser.START_TAG) { require(parser.name == "string"); add(parser.nextText()) }
                        }
                    }
                    else -> error("Invalid preference type")
                }
            }
        }
        return result
    }
    fun encode(values: Map<String, *>): String {
        val output = StringWriter()
        val xml = Xml.newSerializer().apply { setOutput(output); startDocument("UTF-8", true); startTag(null, "map") }
        for ((key, value) in values) {
            val tag = when (value) { is String -> "string"; is Boolean -> "boolean"; is Int -> "int"; is Long -> "long"; is Float -> "float"; is Set<*> -> "set"; else -> error("Invalid preference value") }
            xml.startTag(null, tag).attribute(null, "name", key)
            when (value) {
                is String -> xml.text(value)
                is Set<*> -> value.forEach { item -> xml.startTag(null, "string").text(item as String).endTag(null, "string") }
                else -> xml.attribute(null, "value", value.toString())
            }
            xml.endTag(null, tag)
        }
        xml.endTag(null, "map").endDocument()
        return output.toString()
    }
    fun translationOptions(values: Map<String, *>, profiles: Boolean): Map<String, *> = values.mapValues { (key, value) ->
        if (value !is String) value else when {
            key == "settings" || key.startsWith("novel:") -> org.json.JSONObject(value).also { it.remove("keys") }.toString()
            profiles && key == "profiles" -> org.json.JSONObject(value).also { templates ->
                templates.keys().forEach { name -> templates.getJSONObject(name).remove("keys") }
            }.toString()
            else -> value
        }
    }
    fun portableReader(values: Map<String, *>): Map<String, *> = values.mapValues { (key, value) -> when (key) {
        "fontId" -> (value as String).let { if (it in setOf(ReaderPrefs.FONT_SERIF, ReaderPrefs.FONT_SANS)) it else portable(it, "fonts") }
        "fonts" -> org.json.JSONArray(value as String).also { fonts ->
            for (i in 0 until fonts.length()) fonts.getJSONObject(i).let { it.put("p", portable(it.getString("p"), "fonts")) }
        }.toString()
        else -> value
    } }
    fun portable(reference: String, directory: String): String {
        require(OwnedResources.validBackupReference(reference, directory))
        return "$directory/" + reference.substringAfterLast('/')
    }
}
