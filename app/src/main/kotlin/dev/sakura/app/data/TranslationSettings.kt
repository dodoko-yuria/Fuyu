package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** NONE is a migration/initial state, not a translation provider. */
enum class Provider(
    val id: String,
    private val providerTitle: String,
    val needsKey: Boolean,
    val baseUrl: String,
    val defaultModel: String,
    val keyUrl: String,
) {
    NONE("", "", false, "", "", ""),
    GEMINI("gemini", "Gemini", true, "https://generativelanguage.googleapis.com", "gemini-3.5-flash-lite", "https://aistudio.google.com/apikey"),
    OPENROUTER("openrouter", "OpenRouter", true, "https://openrouter.ai/api/v1", "openrouter/auto", "https://openrouter.ai/keys"),
    DEEPSEEK("deepseek", "DeepSeek", true, "https://api.deepseek.com/v1", "deepseek-chat", "https://platform.deepseek.com/api_keys"),
    MISTRAL("mistral", "Mistral", true, "https://api.mistral.ai/v1", "mistral-small-latest", "https://console.mistral.ai/api-keys"),
    NVIDIA("nvidia", "NVIDIA", true, "https://integrate.api.nvidia.com/v1", "meta/llama-3.3-70b-instruct", "https://build.nvidia.com/settings/api-keys"),
    OLLAMA("ollama", "Ollama Cloud", true, "https://ollama.com/api", "gpt-oss:120b", "https://ollama.com/settings/keys");

    val title: String get() = if (this == NONE) uiText(R.string.translation_select_provider) else providerTitle

    /** Провайдеры с протоколом, совместимым с OpenAI (/chat/completions). */
    val openAiCompatible: Boolean get() = this == OPENROUTER || this == DEEPSEEK || this == MISTRAL || this == NVIDIA
    val isSelected: Boolean get() = this != NONE

    companion object { fun byId(id: String): Provider = entries.firstOrNull { it.id == id } ?: NONE }
}

data class Lang(val code: String, val title: String, val english: String)

object Languages {
    val all = listOf(
        Lang("en", "English", "English"), Lang("ja", "日本語", "Japanese"), Lang("zh", "中文", "Chinese"), Lang("ko", "한국어", "Korean"),
        Lang("ru", "Русский", "Russian"), Lang("uk", "Українська", "Ukrainian"), Lang("es", "Español", "Spanish"),
        Lang("fr", "Français", "French"), Lang("de", "Deutsch", "German"), Lang("pt", "Português", "Portuguese"),
        Lang("it", "Italiano", "Italian"), Lang("tr", "Türkçe", "Turkish"), Lang("vi", "Tiếng Việt", "Vietnamese"),
        Lang("id", "Bahasa Indonesia", "Indonesian"), Lang("pl", "Polski", "Polish"),
    ) + listOf(
        "af", "sq", "am", "ar", "hy", "az", "eu", "be", "bn", "bs", "bg", "ca", "ceb", "zh-CN", "zh-TW", "co", "hr", "cs", "da", "nl", "eo", "et", "fi", "fy", "gl", "ka", "el", "gu", "ht", "ha", "haw", "he", "hi", "hmn", "hu", "is", "ig", "ga", "jw", "kn", "kk", "km", "rw", "ku", "ky", "lo", "la", "lv", "lt", "lb", "mk", "mg", "ms", "ml", "mt", "mi", "mr", "mn", "my", "ne", "no", "ny", "or", "ps", "fa", "pa", "ro", "sm", "gd", "sr", "st", "sn", "sd", "si", "sk", "sl", "so", "su", "sw", "sv", "tl", "tg", "ta", "tt", "te", "th", "tk", "ur", "ug", "uz", "cy", "xh", "yi", "yo", "zu"
    ).map { code ->
        val locale = java.util.Locale.forLanguageTag(code)
        val native = locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        val english = locale.getDisplayLanguage(java.util.Locale.ENGLISH)
        when (code) {
            "zh-CN" -> Lang(code, "简体中文", "Simplified Chinese")
            "zh-TW" -> Lang(code, "繁體中文", "Traditional Chinese")
            else -> Lang(code, native.ifBlank { code }, english.ifBlank { code })
        }
    }
    fun title(code: String): String = all.firstOrNull { it.code == code }?.title ?: code
    fun english(code: String): String = all.firstOrNull { it.code == code }?.english ?: code
}

/** Описание пункта выбора: название и пояснение «для чего» и «в чём плюс». */
data class Choice(val id: String, val title: String, val scenario: String, val advantage: String)

object TranslationChoices {
    val styles get() = listOf(
        Choice("professional", uiText(R.string.ui_041), uiText(R.string.ui_042), uiText(R.string.ui_043)),
        Choice("literary", uiText(R.string.ui_044), uiText(R.string.ui_045), uiText(R.string.ui_046)),
        Choice("conversational", uiText(R.string.ui_047), uiText(R.string.ui_048), uiText(R.string.ui_049)),
        Choice("rough", uiText(R.string.ui_050), uiText(R.string.ui_051), uiText(R.string.ui_052)),
        Choice("minimal", uiText(R.string.ui_053), uiText(R.string.ui_054), uiText(R.string.ui_055)),
    )
    val modifiers get() = listOf(
        Choice("xianxia", uiText(R.string.ui_056), uiText(R.string.ui_057), uiText(R.string.ui_058)),
        Choice("comedy", uiText(R.string.ui_059), uiText(R.string.ui_060), uiText(R.string.ui_061)),
        Choice("darkfantasy", uiText(R.string.ui_062), uiText(R.string.ui_063), uiText(R.string.ui_064)),
        Choice("litrpg", uiText(R.string.ui_065), uiText(R.string.ui_066), uiText(R.string.ui_067)),
        Choice("custom", uiText(R.string.ui_068), uiText(R.string.ui_069), uiText(R.string.ui_070)),
    )
    val modes get() = listOf(
        Choice("classic", uiText(R.string.ui_071), uiText(R.string.ui_072), uiText(R.string.ui_073)),
        Choice("adult", "18+", uiText(R.string.ui_074), uiText(R.string.ui_075)),
    )
    /** Пресет параметров генерации: описание и значения температуры, Top P и Top K. */
    data class GenPreset(val choice: Choice, val temperature: Float, val topP: Float, val topK: Int)

    val generation get() = listOf(
        GenPreset(Choice("canon", uiText(R.string.ui_076), uiText(R.string.ui_077), uiText(R.string.ui_078)), 0.62f, 0.9f, 36),
        GenPreset(Choice("author", uiText(R.string.ui_079), uiText(R.string.ui_080), uiText(R.string.ui_081)), 0.76f, 0.93f, 48),
        GenPreset(Choice("lively", uiText(R.string.ui_082), uiText(R.string.ui_083), uiText(R.string.ui_084)), 0.88f, 0.95f, 56),
        GenPreset(Choice("impulse", uiText(R.string.ui_085), uiText(R.string.ui_086), uiText(R.string.ui_087)), 0.98f, 0.97f, 72),
        GenPreset(Choice("nobrakes", uiText(R.string.ui_088), uiText(R.string.ui_089), uiText(R.string.ui_090)), 1.08f, 0.985f, 96),
    )
    /** Скорость: сколько абзацев в одном запросе и сколько запросов идёт одновременно. */
    val batches = listOf(
        Triple("100-1", 100, 1), Triple("40-2", 40, 2), Triple("50-2", 50, 2), Triple("30-3", 30, 3),
    )
}

/** Translation options are exported separately from shared API credentials. */
data class TranslationSettings(
    val provider: String = Provider.NONE.id,
    val keys: Map<String, String> = emptyMap(),
    val models: Map<String, String> = emptyMap(),
    /** Язык оригинала задаётся явно: автоопределение убрано (на коротких абзацах оно ошибается). */
    val source: String = "en",
    val target: String = "ru",
    val promptMode: String = "classic",
    val style: String = "literary",
    val modifiers: Set<String> = emptySet(),
    val customModifier: String = "",
    val genPreset: String = "canon",
    val temperature: Float = 0.62f,
    val topP: Float = 0.9f,
    val topK: Int = 36,
    val batch: String = "40-2",
    val cache: Boolean = true,
    val saveIllustrations: Boolean = false,
    /** Только Gemini: не блокировать ответы по порогам безопасности (документированная настройка API). */
    val relaxGeminiFilters: Boolean = false,
    val delayMs: Int = 0,
    val retryEnabled: Boolean = true,
    val retryCount: Int = 3,
    val retryDelaySeconds: Int = 5,
    val retryBackoff: Boolean = true,
    val reviewSuspect: Boolean = false,
    val diagnosticPreview: Boolean = false,
    val contextEnabled: Boolean = false,
    val contextDepth: Int = 3,
    val contextChars: Int = 6000,
    /** Per-request data, never persisted in preferences or profiles. */
    val contextSnapshot: String = "",
) {
    val prov: Provider get() = Provider.byId(provider)
    val key: String get() = keys[provider].orEmpty().trim()
    val model: String get() = models[provider].orEmpty().trim().ifEmpty { prov.defaultModel }
    val batchSize: Int get() = TranslationChoices.batches.firstOrNull { it.first == batch }?.second ?: 40
    val parallel: Int get() = TranslationChoices.batches.firstOrNull { it.first == batch }?.third ?: 2

    /** Всё, от чего зависит результат перевода: по этой строке кэш понимает, что глава уже переведена так же. */
    fun fingerprint(): String = baseFingerprint() + if (prov.isSelected && contextEnabled && contextSnapshot.isNotBlank())
        "|context-v1:" + java.security.MessageDigest.getInstance("SHA-256").digest(contextSnapshot.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        else ""

    internal fun baseFingerprint(): String =
        "sakura-v2|" + promptHash(listOf(provider, model, source, target, promptMode, style, modifiers.sorted().joinToString(","), customModifier, temperature, topP, topK, relaxGeminiFilters, reviewSuspect).joinToString("") { value -> val str = value.toString(); "${str.length}:$str" })
}

class TranslationPrefs(context: Context) {
    private val legacy = context.getSharedPreferences("sakura_translate", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("sakura_translation_options", Context.MODE_PRIVATE)
    private val credentials = context.getSharedPreferences("sakura_translation_credentials", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<TranslationSettings> = _state.asStateFlow()

    @Synchronized fun update(f: (TranslationSettings) -> TranslationSettings) {
        val current = _state.value
        val next = f(current)
        TranslationOptionsValidation.check(toJson(next))
        if (next.keys != current.keys) credentials.edit().putString("keys", JSONObject(next.keys).toString()).apply()
        if (next.copy(keys = current.keys) != current) prefs.edit().putString("settings", toJson(next).toString()).apply()
        _state.value = next
    }

    private fun toJson(s: TranslationSettings): JSONObject = JSONObject()
        .put("provider", s.provider)
        .put("models", JSONObject(s.models))
        .put("source", s.source).put("target", s.target)
        .put("promptMode", s.promptMode).put("style", s.style)
        .put("modifiers", JSONArray(s.modifiers.toList())).put("customModifier", s.customModifier)
        .put("genPreset", s.genPreset).put("temperature", s.temperature.toDouble()).put("topP", s.topP.toDouble()).put("topK", s.topK)
        .put("batch", s.batch).put("cache", s.cache).put("saveIllustrations", s.saveIllustrations).put("relaxGeminiFilters", s.relaxGeminiFilters)
        .put("delayMs", s.delayMs)
        .put("retryEnabled", s.retryEnabled).put("retryCount", s.retryCount)
        .put("retryDelaySeconds", s.retryDelaySeconds).put("retryBackoff", s.retryBackoff)
        .put("reviewSuspect", s.reviewSuspect).put("diagnosticPreview", s.diagnosticPreview)
        .put("contextEnabled", s.contextEnabled).put("contextDepth", s.contextDepth).put("contextChars", s.contextChars)


    private val profilePrefs = context.getSharedPreferences("sakura_translate_profiles", Context.MODE_PRIVATE)
    private fun objectFrom(key: String) = runCatching { JSONObject(profilePrefs.getString(key, "{}") ?: "{}") }.getOrDefault(JSONObject())
    private val _profiles = MutableStateFlow(objectFrom("profiles").let { o ->
        o.keys().asSequence().mapNotNull { name -> runCatching { name to decode(o.getJSONObject(name)).copy(keys = emptyMap()) }.getOrNull() }.toMap()
    })
    val profiles = _profiles.asStateFlow()
    private val _assignments = MutableStateFlow(objectFrom("assignments").let { o -> o.keys().asSequence().associateWith { o.optString(it) } })
    val assignments = _assignments.asStateFlow()
    private val _novelSettings = MutableStateFlow<Map<String, TranslationSettings>>(emptyMap())
    val novelSettings = _novelSettings.asStateFlow()

    /** New novel snapshots inherit translation defaults, but never inherit the global custom prompt. */
    private fun novelDefaults(global: TranslationSettings) =
        global.copy(customModifier = "", modifiers = global.modifiers - "custom")

    /** Each novel owns a snapshot; named profiles are reusable templates. Credentials stay shared. */
    @Synchronized fun updateFor(novel: String?, change: (TranslationSettings) -> TranslationSettings) {
        if (novel == null) {
            update(change)
            return
        }
        val current = settingsFor(novel)
        val updated = change(current)
        if (updated.keys != current.keys) update { it.copy(keys = updated.keys) }
        val next = updated.copy(keys = emptyMap(), contextSnapshot = "")
        if (next != _novelSettings.value[novel]) {
            storeNovel(novel, next)
            if (novel in _assignments.value) {
                _assignments.value = _assignments.value - novel
                persistAssignments()
            }
        }
    }

    private fun storeNovel(novel: String, settings: TranslationSettings) {
        val clean = settings.copy(keys = emptyMap(), contextSnapshot = "")
        TranslationOptionsValidation.check(toJson(clean))
        profilePrefs.edit().putString("novel:$novel", toJson(clean).put("customPromptIndependent", true).toString()).apply()
        _novelSettings.value = _novelSettings.value + (novel to clean)
    }

    private fun persistAssignments() {
        profilePrefs.edit().putString("assignments", JSONObject(_assignments.value).toString()).apply()
    }

    @Synchronized internal fun forgetNovel(novel: String) {
        _novelSettings.value = _novelSettings.value - novel
        _assignments.value = _assignments.value - novel
        profilePrefs.edit().remove("novel:$novel").putString("assignments", JSONObject(_assignments.value).toString()).apply()
    }

    @Synchronized fun saveProfile(name: String, novel: String? = null) {
        val n = name.trim().take(80)
        if (n.isEmpty()) return
        val settings = settingsFor(novel).copy(keys = emptyMap(), contextSnapshot = "")
        _profiles.value = _profiles.value + (n to settings)
        if (novel != null) {
            storeNovel(novel, settings)
            _assignments.value = _assignments.value + (novel to n)
        }
        persistProfiles()
    }
    @Synchronized fun applyProfile(name: String, novel: String? = null) {
        _profiles.value[name]?.let { profile ->
            if (novel == null) update { profile.copy(keys = it.keys) }
            else assignProfile(novel, name)
        }
    }
    @Synchronized fun deleteProfile(name: String) {
        _profiles.value = _profiles.value - name
        _assignments.value = _assignments.value.filterValues { it != name }
        persistProfiles()
    }
    @Synchronized fun assignProfile(novel: String, name: String?) {
        if (name != null) {
            val template = _profiles.value[name] ?: return
            storeNovel(novel, template)
            _assignments.value = _assignments.value + (novel to name)
        } else {
            ensureNovelProfile(novel)
            _assignments.value = _assignments.value - novel
        }
        persistAssignments()
    }

    @Synchronized fun settingsFor(novel: String?): TranslationSettings {
        val global = state.value
        if (novel == null) return global
        val settings = _novelSettings.value[novel] ?: run {
            val saved = profilePrefs.getString("novel:$novel", null)
            if (saved == null) return _assignments.value[novel]?.let { _profiles.value[it] }?.copy(keys = global.keys) ?: novelDefaults(global)
            val json = JSONObject(saved)
            val local = decode(json)
            // Older automatic snapshots copied the global custom prompt. Remove only an
            // exact duplicate with equivalent activation, never a distinct or named prompt.
            val duplicated = !json.optBoolean("customPromptIndependent") && novel !in _assignments.value &&
                local.customModifier.isNotBlank() && local.customModifier == global.customModifier &&
                ("custom" !in local.modifiers || "custom" in global.modifiers)
            val independent = if (duplicated) novelDefaults(local) else local
            val clean = independent.copy(keys = emptyMap(), contextSnapshot = "")
            if (!json.optBoolean("customPromptIndependent")) {
                storeNovel(novel, clean)
            } else {
                _novelSettings.value = _novelSettings.value + (novel to clean)
            }
            clean
        }
        return settings.copy(keys = global.keys)
    }
    @Synchronized fun ensureNovelProfile(novel: String): TranslationSettings {
        val current = settingsFor(novel)
        if (novel !in _novelSettings.value) storeNovel(novel, current)
        return current
    }

    /** Request-only settings: never put combined text into the editor, profiles or preferences.
     * Both single-chapter and queue translation use this same snapshot and fingerprint. */
    @Synchronized fun translationSettingsFor(novel: String): TranslationSettings {
        val local = ensureNovelProfile(novel)
        val global = state.value
        val common = global.customModifier.trim().takeIf { "custom" in global.modifiers }.orEmpty()
        if (common.isBlank()) return local
        val specific = local.customModifier.trim().takeIf { "custom" in local.modifiers }.orEmpty()
        val combined = when {
            specific.isBlank() || specific == common -> common
            else -> "### GLOBAL TRANSLATION RULES\n$common\n\n" +
                "### NOVEL-SPECIFIC TRANSLATION RULES\n" +
                "If these rules conflict with the global custom rules, follow the novel-specific rules.\n$specific"
        }
        // TranslationPrompts already adds the mandatory response protocol after custom rules.
        return local.copy(modifiers = local.modifiers + "custom", customModifier = combined)
    }

    private val _tokenUsage = MutableStateFlow(objectFrom("tokenUsage").let { o -> o.keys().asSequence().associateWith { o.optLong(it).coerceAtLeast(0) } })
    val tokenUsage = _tokenUsage.asStateFlow()
    @Synchronized fun recordTokens(provider: String, count: Long) {
        if (count <= 0) return
        val old = _tokenUsage.value[provider] ?: 0L
        _tokenUsage.value = _tokenUsage.value + (provider to (old + count.coerceAtMost(Long.MAX_VALUE - old)))
        profilePrefs.edit().putString("tokenUsage", JSONObject(_tokenUsage.value).toString()).apply()
    }

    init {
        // Materialize old assignments before a shared template can be changed or deleted.
        _assignments.value.keys.forEach { ensureNovelProfile(it) }
        runCatching {
            val profiles = objectFrom("profiles")
            var changed = false
            profiles.keys().forEach { name ->
                profiles.optJSONObject(name)?.let { profile ->
                    if (profile.remove("glossary") != null) changed = true
                    if (profile.remove("keys") != null) changed = true
                }
            }
            if (changed) profilePrefs.edit().putString("profiles", profiles.toString()).apply()
        }
    }

    private fun persistProfiles() {
        val o = JSONObject()
        _profiles.value.forEach { (name, profile) -> o.put(name, toJson(profile.copy(keys = emptyMap()))) }
        profilePrefs.edit().putString("profiles", o.toString()).putString("assignments", JSONObject(_assignments.value).toString()).apply()
    }

    private fun decode(raw: JSONObject): TranslationSettings {
        val o = TranslationOptionsValidation.readable(raw)
        val d = TranslationSettings()
        fun map(name: String): Map<String, String> = o.optJSONObject(name)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
        return TranslationSettings(
            provider = Provider.byId(o.optString("provider", d.provider)).id, keys = map("keys") - "google", models = map("models") - "google",
            source = o.optString("source", d.source).let { if (it == "auto") "en" else it }, target = o.optString("target", d.target),
            promptMode = o.optString("promptMode", d.promptMode), style = o.optString("style", d.style),
            modifiers = o.optJSONArray("modifiers")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
            customModifier = o.optString("customModifier", ""),
            genPreset = o.optString("genPreset", d.genPreset),
            temperature = o.optDouble("temperature", d.temperature.toDouble()).toFloat(),
            topP = o.optDouble("topP", d.topP.toDouble()).toFloat(),
            topK = o.optInt("topK", d.topK),
            batch = o.optString("batch", d.batch), cache = o.optBoolean("cache", true),
            saveIllustrations = o.optBoolean("saveIllustrations", false),
            relaxGeminiFilters = o.optBoolean("relaxGeminiFilters", false),
            delayMs = o.optInt("delayMs").coerceIn(0, 5000),
            retryEnabled = o.optBoolean("retryEnabled", d.retryEnabled),
            retryCount = o.optInt("retryCount", d.retryCount).coerceIn(1, 10),
            retryDelaySeconds = o.optInt("retryDelaySeconds", d.retryDelaySeconds).coerceIn(1, 60),
            retryBackoff = o.optBoolean("retryBackoff", d.retryBackoff),
            reviewSuspect = o.optBoolean("reviewSuspect", false), diagnosticPreview = o.optBoolean("diagnosticPreview", false),
            contextEnabled = o.optBoolean("contextEnabled", false),
            contextDepth = o.optInt("contextDepth", 3).coerceIn(1, 5),
            contextChars = o.optInt("contextChars", 6000).coerceIn(2000, 8000),
        )
    }

    private fun load(): TranslationSettings {
        val oldKey = legacy.getString("geminiKey", "").orEmpty()
        val oldSettings = runCatching { legacy.getString("settings", null)?.let { decode(JSONObject(it)) } }.getOrNull()
            ?: TranslationSettings(
            provider = Provider.byId(legacy.getString("engine", Provider.NONE.id).orEmpty()).id,
            keys = if (oldKey.isNotEmpty()) mapOf(Provider.GEMINI.id to oldKey) else emptyMap(),
            models = legacy.getString("geminiModel", null)?.let { mapOf(Provider.GEMINI.id to it) }.orEmpty(),
        )
        val rawKeys = credentials.getString("keys", null)
        val keys = if (rawKeys == null) oldSettings.keys else runCatching {
            val stored = JSONObject(rawKeys)
            stored.keys().asSequence().associateWith(stored::getString)
        }.getOrDefault(emptyMap())
        val rawOptions = prefs.getString("settings", null)
        val options = runCatching { rawOptions?.let { decode(JSONObject(it)) } }.getOrNull() ?: oldSettings
        if (legacy.all.isNotEmpty()) {
            val savedKeys = rawKeys != null || credentials.edit().putString("keys", JSONObject(keys).toString()).commit()
            val savedOptions = rawOptions != null || prefs.edit().putString("settings", toJson(options).toString()).commit()
            if (savedKeys && savedOptions) legacy.edit().clear().commit()
        }
        return options.copy(keys = keys)
    }
}

/** Only results produced by the current validation protocol may be resumed. */
internal fun resumeFingerprintMatches(saved: String?, current: String): Boolean =
    saved != null && saved.startsWith("sakura-v2|") && saved == current

internal fun promptHash(value: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
