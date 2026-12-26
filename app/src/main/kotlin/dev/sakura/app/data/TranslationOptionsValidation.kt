package dev.sakura.app.data

import org.json.JSONArray
import org.json.JSONObject

/** Shared by live loading and backup preparation. Unknown fields remain forward compatible. */
internal object TranslationOptionsValidation {
    fun readable(value: JSONObject): JSONObject = JSONObject(value.toString()).apply {
        for (key in keys().asSequence().toList()) {
            try { check(JSONObject().put(key, get(key)), credentialsAllowed = true) }
            catch (_: IllegalArgumentException) {
                remove(key)
                dev.sakura.plugin.AppLog.w("translate", "Invalid saved translation option: $key")
            }
        }
    }
    fun check(value: JSONObject, credentialsAllowed: Boolean = false) {
        require(credentialsAllowed || !value.has("keys")) { "Credentials cannot be restored as options" }
        for (key in listOf("provider", "source", "target", "promptMode", "style", "customModifier", "genPreset", "batch")) {
            if (value.has(key)) require(value.get(key) is String) { "Invalid translation option: $key" }
        }
        for (key in listOf("cache", "saveIllustrations", "relaxGeminiFilters", "retryEnabled", "retryBackoff", "reviewSuspect", "diagnosticPreview", "contextEnabled", "customPromptIndependent")) {
            if (value.has(key)) require(value.get(key) is Boolean) { "Invalid translation option: $key" }
        }
        fun number(key: String, min: Double, max: Double, integer: Boolean = false) {
            if (!value.has(key)) return
            val raw = value.get(key)
            require(raw is Number) { "Invalid translation option: $key" }
            val n = raw.toDouble()
            require(n.isFinite() && n in min..max && (!integer || n % 1.0 == 0.0)) { "Invalid translation option: $key" }
        }
        number("temperature", 0.0, 2.0)
        number("topP", 0.0, 1.0)
        number("topK", 1.0, 100.0, true)
        number("delayMs", 0.0, 5000.0, true)
        number("retryCount", 1.0, 10.0, true)
        number("retryDelaySeconds", 1.0, 60.0, true)
        number("contextDepth", 1.0, 5.0, true)
        number("contextChars", 2000.0, 8000.0, true)
        if (value.has("modifiers")) {
            val array = value.get("modifiers")
            require(array is JSONArray)
            for (i in 0 until array.length()) require(array.get(i) is String)
        }
        for (field in listOf("models", "keys")) if (value.has(field)) {
            val entries = value.get(field)
            require(entries is JSONObject)
            require(entries.keys().asSequence().all { entries.get(it) is String })
        }
    }
}
