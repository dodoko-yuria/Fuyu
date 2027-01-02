// SPDX-License-Identifier: GPL-3.0-only
// Ranking weights and popular-source rules adapted from Kotatsu-Redo SourceRank.
package dev.fuyu.app.manga

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class SourceScore(val stability: Double, val popularity: Double, val samples: Int) {
    val proven get() = samples >= 5
}

internal fun sourceComposite(score: SourceScore?, local: Double, median: Double, affinity: Double = .5,
    observations: Int = 0): Double {
    val global = score?.takeIf { it.proven }
    val stability = global?.stability ?: median
    val popularity = global?.popularity ?: median
    val n = observations.coerceAtLeast(0).toDouble()
    val confidence = n / (n + 10.0)
    val blended = local * confidence + stability * (1.0 - confidence)
    return (.40 * stability + .20 * popularity + .30 * blended + .10 * affinity.coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)
}

internal fun popularSources(scores: Map<String, SourceScore>, language: String, locale: (String) -> String?): Set<String> =
    scores.entries.filter { it.value.proven && it.value.popularity >= .8 && locale(it.key) != null }
        .sortedWith(compareByDescending<Map.Entry<String, SourceScore>> { locale(it.key) == language }
            .thenByDescending { it.value.popularity }.thenBy { it.key })
        .take(10).mapTo(hashSetOf()) { it.key }

/** Public aggregates only. Requests contain a region and no account or reading information. */
internal class SourceScores(context: Context) {
    private val prefs = context.roomPreferences("fuyu_public_source_scores")
    private val region = Locale.getDefault().country.takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "OTHER"
    private val lock = Mutex()
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private fun parse(raw: String): Pair<Map<String, SourceScore>, Double> {
        val root = JSONObject(raw)
        val median = root.optDouble("median_composite", .5).takeIf { it.isFinite() && it in 0.0..1.0 } ?: .5
        val rows = root.getJSONArray("sources")
        require(rows.length() <= 10000)
        val scores = buildMap {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val name = row.optString("source").takeIf { it.matches(Regex("[A-Za-z0-9_]{1,100}")) } ?: continue
                val stability = row.optDouble("stability")
                val popularity = row.optDouble("popularity")
                if (stability.isFinite() && popularity.isFinite() && stability in 0.0..1.0 && popularity in 0.0..1.0)
                    put(name, SourceScore(stability, popularity, row.optInt("samples").coerceAtLeast(0)))
            }
        }
        return scores to median
    }
    private fun cached() = runCatching { parse(prefs.getString("data:$region", "") ?: "") }
        .getOrDefault(emptyMap<String, SourceScore>() to .5)
    private val _state = MutableStateFlow(cached())
    val state = _state.asStateFlow()

    suspend fun refresh() = lock.withLock {
        val now = System.currentTimeMillis()
        val last = prefs.getLong("time:$region", 0)
        if (last > 0 && now - last in 0 until 24 * 60 * 60 * 1000L) return@withLock
        try {
            val result = withContext(Dispatchers.IO) {
                val request = Request.Builder().url("https://community.kotatsuredo.app/v1/sources/scores?region=$region").build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful)
                    val body = requireNotNull(response.body).source()
                    require(!body.request(2L * 1024 * 1024 + 1))
                    val raw = body.readUtf8()
                    raw to parse(raw)
                }
            }
            prefs.edit().putString("data:$region", result.first).putLong("time:$region", now).apply()
            _state.value = result.second
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep the last valid public snapshot. */ }
    }
}
