// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami


data class GeminiTranslationParams(
    val apiKey: String,
    val model: String,
    val sourceLang: String,
    val targetLang: String,
    val reasoningEffort: String,
    val budgetTokens: Int,
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val promptMode: GeminiPromptMode,
    val promptModifiers: String,
    val provider: NovelTranslationProvider = NovelTranslationProvider.GEMINI,
    val relaxFilters: Boolean = false,
)

data class OpenRouterTranslationParams(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val sourceLang: String,
    val targetLang: String,
    val promptMode: GeminiPromptMode,
    val promptModifiers: String,
    val temperature: Float,
    val topP: Float,
    val reasoningEffort: String? = null,
)

data class DeepSeekTranslationParams(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val sourceLang: String,
    val targetLang: String,
    val promptMode: GeminiPromptMode,
    val promptModifiers: String,
    val temperature: Float,
    val topP: Float,
    val reasoningEffort: String = "none",
    val presencePenalty: Float = 0.15f,
    val frequencyPenalty: Float = 0.15f,
)

data class MistralTranslationParams(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val sourceLang: String,
    val targetLang: String,
    val promptMode: GeminiPromptMode,
    val promptModifiers: String,
    val temperature: Float,
    val topP: Float,
    val reasoningEffort: String? = null,
)
