// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import java.io.IOException

class DeepSeekModelsService(
    private val client: OkHttpClient,
    private val json: Json,
) {

    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
    ): List<String> {
        val normalizedBaseUrl = normalizeDeepSeekBaseUrl(baseUrl)
        if (normalizedBaseUrl.isBlank()) return emptyList()
        if (apiKey.isBlank()) return emptyList()

        val responseText = withIOContext {
            val response = client.newCall(
                GET(
                    url = "$normalizedBaseUrl/models",
                    headers = headersOf("Authorization", "Bearer $apiKey"),
                ),
            ).await()
            response.use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                it.body?.string().orEmpty()
            }
        }

        val payload = runCatching { json.parseToJsonElement(responseText) as? JsonObject }
            .getOrNull()
            ?: return emptyList()
        val data = payload["data"].asArrayOrNull().orEmpty()
        return data.mapNotNull { entry ->
            entry.asObjectOrNull()?.get("id").asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
        }.distinct()
            .sorted()
    }
}

private fun normalizeDeepSeekBaseUrl(baseUrl: String): String {
    return baseUrl.trim().trimEnd('/')
}
