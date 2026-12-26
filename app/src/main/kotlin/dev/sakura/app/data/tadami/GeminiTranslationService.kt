// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

class GeminiTranslationService(
    private val client: OkHttpClient,
    private val json: Json,
    private val promptResolver: GeminiPromptResolver,
) {

    suspend fun translateBatch(
        segments: List<String>,
        params: GeminiTranslationParams,
        onLog: ((String) -> Unit)? = null,
    ): List<String?>? {
        if (segments.isEmpty()) return emptyList()
        if (params.apiKey.isBlank()) return null

        val preparedSegments = segments
        val promptFamily = resolveNovelTranslationPromptFamily(params.targetLang)
        val taggedInput = preparedSegments.mapIndexed { index, text ->
            "<s i='$index'>$text</s>"
        }.joinToString("\\n")
        val userPrompt = buildUserPrompt(params.sourceLang, params.targetLang, taggedInput, promptFamily)
        val systemPrompt = buildSystemPrompt(params.promptMode, params.promptModifiers, promptFamily)
        val userContentText = "$systemPrompt\\n\\n$userPrompt"
        val requestModel = params.model
        val requestTemperature = params.temperature
        val requestTopP = params.topP
        val requestTopK = params.topK
        val requestMaxOutputTokens = GEMINI_TRANSLATION_MAX_OUTPUT_TOKENS
        onLog?.invoke("request budget=$requestMaxOutputTokens; inputChars=${userContentText.length}")
        val requestThinkingLevel = normalizeTranslationReasoningEffort(params.provider, params.model.normalizeGeminiModelId(), params.reasoningEffort)

        val requestBody = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", userContentText) })
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("maxOutputTokens", requestMaxOutputTokens)
                    put("temperature", requestTemperature)
                    put("topP", requestTopP)
                    put("topK", requestTopK)
                    if (!requestThinkingLevel.isNullOrBlank()) {
                        put(
                            "thinkingConfig",
                            buildJsonObject {
                                // Match lnreader behavior: send only thinkingLevel.
                                put("thinkingLevel", requestThinkingLevel)
                            },
                        )
                    }
                },
            )
            if (params.relaxFilters) put(
                "safetySettings",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("category", "HARM_CATEGORY_HATE_SPEECH")
                            put("threshold", "BLOCK_NONE")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("category", "HARM_CATEGORY_SEXUALLY_EXPLICIT")
                            put("threshold", "BLOCK_NONE")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("category", "HARM_CATEGORY_DANGEROUS_CONTENT")
                            put("threshold", "BLOCK_NONE")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("category", "HARM_CATEGORY_HARASSMENT")
                            put("threshold", "BLOCK_NONE")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("category", "HARM_CATEGORY_CIVIC_INTEGRITY")
                            put("threshold", "BLOCK_NONE")
                        },
                    )
                },
            )
        }

        val responseText = runCatching {
            withIOContext {
                val url = buildString {
                    append("https://generativelanguage.googleapis.com/v1beta/models/")
                    append(requestModel)
                    append(":generateContent")
                }
                val request = POST(
                    url = url,
                    headers = headersOf("Content-Type", "application/json", "x-goog-api-key", params.apiKey),
                    body = requestBody.toString().toRequestBody(jsonMime),
                )
                client.newCall(request).useTranslationResponse {
                    if (!it.isSuccessful) {
                        val rawBody = it.body?.string().orEmpty()
                        val modelError = extractGeminiApiErrorMessage(rawBody)
                        val details = modelError ?: rawBody.take(1200)
                        onLog?.invoke("🚫 Gemini API error ${it.code}: $details")
                        return@useTranslationResponse null
                    }
                    it.body?.string().orEmpty().also { body -> reportTranslationUsage(body) }
                }
            }
        }.onFailure { error ->
            if (error is kotlinx.coroutines.CancellationException || error is TranslationRequestException) throw error
            onLog?.invoke("🚫 Gemini request exception: ${formatAiTranslationThrowableForLog(error)}")
        }.getOrNull() ?: return null

        val payload = runCatching { json.parseToJsonElement(responseText) as? JsonObject }
            .getOrNull()
            ?: run {
                onLog?.invoke("🚫 Gemini response is not valid JSON object. Raw: ${responseText.take(600)}")
                return null
            }

        payload["promptFeedback"]?.asObjectOrNull()?.let { feedback ->
            onLog?.invoke("🛡️ Prompt feedback: ${feedback.toString().take(240)}")
        }
        payload["usageMetadata"]?.asObjectOrNull()?.let { usage ->
            onLog?.invoke("🧠 Usage: ${usage.toString().take(240)}")
        }

        val firstCandidate = payload["candidates"]
            .asArrayOrNull()
            ?.firstOrNull()
            ?.asObjectOrNull()

        if (firstCandidate == null) {
            onLog?.invoke("🚫 Gemini response has no candidates. Payload: ${payload.toString().take(600)}")
            return null
        }

        val parts = firstCandidate["content"]
            .asObjectOrNull()
            ?.get("parts")
            .asArrayOrNull()

        val candidateText = parts.orEmpty().mapNotNull { part ->
            val obj = part.asObjectOrNull() ?: return@mapNotNull null
            if (obj["thought"].asLooseStringOrNull() == "true" || obj.containsKey("functionCall") || obj.containsKey("functionResponse")) null
            else obj["text"].asStringOrNull()
        }.joinToString("")
        return parseGeneratedSegments(candidateText, preparedSegments.size, firstCandidate["finishReason"].asStringOrNull(), onLog)
    }

    private fun buildSystemPrompt(
        mode: GeminiPromptMode,
        modifiers: String,
        family: NovelTranslationPromptFamily,
    ): String {
        val basePrompt = promptResolver.resolveSystemPrompt(mode, family = family)
        if (modifiers.isBlank()) return basePrompt
        return basePrompt + "\\n\\n" + modifiers.trim()
    }

    private fun buildUserPrompt(
        sourceLang: String,
        targetLang: String,
        taggedInput: String,
        family: NovelTranslationPromptFamily,
    ): String {
        return buildNovelTranslationUserPrompt(
            sourceLang = sourceLang,
            targetLang = targetLang,
            taggedInput = taggedInput,
            family = family,
        )
    }
}

