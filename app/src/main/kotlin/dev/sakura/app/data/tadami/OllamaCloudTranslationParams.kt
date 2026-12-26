// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami


data class OllamaCloudTranslationParams(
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
