// Adapted from Tadami-Aniyomi-fork (Apache-2.0); see LICENSE-TADAMI and NOTICE.
package dev.sakura.app.data.tadami

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import java.io.IOException

open class BaseOpenAiModelsService(
    private val client: OkHttpClient,
    private val json: Json,
) {
    protected suspend fun fetchModelIds(
        baseUrl: String,
        apiKey: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): List<String> {
        val normalizedBaseUrl = baseUrl.trim().trimEnd('/')
        if (normalizedBaseUrl.isBlank()) return emptyList()
        if (apiKey.isBlank()) return emptyList()

        val responseText = withIOContext {
            val request = GET(
                url = "$normalizedBaseUrl/models",
                headers = headersOf(
                    "Authorization",
                    "Bearer $apiKey",
                    *extraHeaders.flatMap { listOf(it.key, it.value) }.toTypedArray(),
                ),
            )
            val response = client.newCall(request).await()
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
        }.distinct().sorted()
    }
}
