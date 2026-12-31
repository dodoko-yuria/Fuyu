// SPDX-License-Identifier: GPL-3.0-only
// Notification scheduling and suggestion selection adapted from Kotatsu-Redo SuggestionsWorker.
package dev.fuyu.app.manga

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.fuyu.app.MainActivity
import dev.fuyu.app.R
import dev.fuyu.app.lock.AppLockStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

internal fun mayNotify(now: Long, lastTime: Long, shown: Set<String>, key: String, permitted: Boolean): Boolean =
    permitted && key !in shown && (lastTime <= 0 || now >= lastTime && now - lastTime >= TimeUnit.HOURS.toMillis(24))

internal data class RecommendationOffer(val key: String, val title: String, val catalog: String?,
    val entry: ShelfEntry? = null) {
    fun json() = JSONObject().put("key", key).put("title", title).put("catalog", catalog).put("entry", entry?.json())
    companion object {
        fun from(o: JSONObject) = RecommendationOffer(o.getString("key"), o.getString("title"),
            if (o.isNull("catalog")) null else o.optString("catalog"), o.optJSONObject("entry")?.let { ShelfEntry.from(it) })
    }
}
internal class RecommendationNotices(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_recommendation_notices", Context.MODE_PRIVATE)
    private fun shown() = prefs.getStringSet("shown", emptySet()).orEmpty().toSet()
    fun eligible(key: String, now: Long, permitted: Boolean) = mayNotify(now, prefs.getLong("time", 0), shown(), key, permitted)
    @Synchronized fun record(offer: RecommendationOffer, now: Long): String {
        val token = mangaKey("notice", offer.key, now)
        val recent = (shown().toList() + offer.key).takeLast(200).toSet()
        check(prefs.edit().putString("offer", offer.json().toString()).putString("token", token)
            .putLong("time", now).putStringSet("shown", recent).commit())
        return token
    }
    fun token(offer: RecommendationOffer, now: Long) = mangaKey("notice", offer.key, now)
    @Synchronized fun take(token: String): RecommendationOffer? {
        if (prefs.getString("token", null) != token) return null
        val offer = runCatching { RecommendationOffer.from(JSONObject(prefs.getString("offer", "{}") ?: "{}")) }.getOrNull()
        prefs.edit().remove("offer").remove("token").commit()
        return offer
    }
    fun cancelOffer() { prefs.edit().remove("offer").remove("token").apply() }
}

internal object RecommendationScheduler {
    const val JOB = 84303
    const val NOTIFICATION = 84303
    const val CHANNEL = "recommendations"
    const val ACTION = "dev.fuyu.app.OPEN_RECOMMENDATION"
    val mutex = Mutex()
    fun schedule(context: Context, enabled: Boolean, startup: Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) {
            scheduler.cancel(JOB)
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION)
            RecommendationNotices(context).cancelOffer()
            return
        }
        if (startup && scheduler.getPendingJob(JOB) != null) return
        val job = JobInfo.Builder(JOB, ComponentName(context, MangaRecommendationJob::class.java))
            .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(TimeUnit.HOURS.toMillis(24)).build()
        runCatching { scheduler.schedule(job) }
    }
}

class MangaRecommendationJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    RecommendationScheduler.mutex.withLock { update() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A later scheduled run can retry. */ }
            finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }
    private suspend fun update() {
        val repo = GlobalContext.get().get<MangaRepository>()
        val options = repo.recommendationPreferences.state.value
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (!options.notifications || !manager.areNotificationsEnabled() ||
            Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !repo.recommendationNetwork.allowed(options.wifiOnly)) return
        val offers = repo.recommendationNetwork.guarded(options.wifiOnly) {
            val entries = repo.shelf.entries.value
            val excluded = entries.filter { (options.excludeLibrary && it.favorite) || (options.excludeRead && it.lastRead > 0) }
            val excludedKeys = excluded.mapTo(hashSetOf()) { it.key } + options.hidden
            val excludedWorks = excluded.map { WorkIdentity(it.key, it.source, it.title, authors = it.authors) }
            val evidence = if (options.personal) entries.filter { it.favorite || it.lastRead > 0 }
                .sortedByDescending { it.lastRead }.take(12).map { entry ->
                    ReadingEvidence(repo.recommendationSeedTags(entry), entry.lastRead, entry.progress, entry.favorite)
                } else emptyList()
            val local = mutableListOf<org.koitharu.kotatsu.parsers.model.Manga>()
            for (source in repo.sources.filter { it.name in repo.sourceSelection.enabled.value &&
                    (options.adult || it.contentType != org.koitharu.kotatsu.parsers.model.ContentType.HENTAI) &&
                    (options.sources.isEmpty() || it.name in options.sources) &&
                    (options.languages.isEmpty() || it.locale in options.languages) }.take(4)) {
                try { local += repo.catalog(source, 0, "", null).manga }
                catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
            val external = mutableListOf<ExternalManga>()
            val seeds = if (options.shareTitles) entries.filter { it.favorite }.sortedByDescending { it.lastRead }.take(3).map { it.title }
                else emptyList()
            for (catalog in options.catalogs) {
                try {
                    val current = repo.recommendationPreferences.state.value
                    if (catalog in current.catalogs) external += repo.loadRecommendationCatalog(catalog, current,
                        if (current.shareTitles) seeds else emptyList())
                } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
            val localAllowed = local.filter { manga ->
                mangaKey(manga.source.name, manga.id) !in excludedKeys &&
                    (options.adult || manga.contentRating?.name != "ADULT") &&
                    manga.tags.none { normalizedGenre(it.title) in options.excludedGenres }
            }
            val externalAllowed = external.filter { it.key !in options.hidden && excludedWorks.none { saved ->
                    sameWork(saved, WorkIdentity(it.key, it.catalog, it.title, it.aliases, it.authors, it.workIds, it.genres, it.format))
                } &&
                (options.excludedGenres.isEmpty() || it.genres.isNotEmpty()) &&
                it.genres.none { g -> normalizedGenre(g) in options.excludedGenres } }
            val ids = localAllowed.map { WorkIdentity(mangaKey(it.source.name, it.id), it.source.name, it.title,
                it.altTitles, it.authors, genres = it.tags.mapTo(hashSetOf()) { tag -> normalizedGenre(tag.title) }) } +
                externalAllowed.map { WorkIdentity(it.key, it.catalog, it.title, it.aliases, it.authors, it.workIds, it.genres, it.format) }
            val ordered = rankWorks(ids, evidence, options.personal, System.currentTimeMillis())
            ordered.mapNotNull { work ->
                val key = work.primary.key
                val manga = localAllowed.find { mangaKey(it.source.name, it.id) == key }
                val other = externalAllowed.find { it.key == key }
                when {
                    manga != null -> RecommendationOffer(key, manga.title, null, ShelfEntry.from(manga, false, 0))
                    other != null -> RecommendationOffer(key, other.title, other.catalog)
                    else -> null
                }
            }
        }
        val current = repo.recommendationPreferences.state.value
        if (!current.notifications || current != options) return
        val notices = RecommendationNotices(this)
        val now = System.currentTimeMillis()
        val offer = offers.firstOrNull { notices.eligible(it.key, now, true) && it.key !in current.hidden } ?: return
        manager.createNotificationChannel(NotificationChannel(RecommendationScheduler.CHANNEL,
            getString(R.string.fuyu_recommendations), NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(RecommendationScheduler.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val token = notices.token(offer, now)
        val intent = Intent(this, MainActivity::class.java).setAction(RecommendationScheduler.ACTION)
            .setData(Uri.parse("fuyu-recommendation://offer/$token"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, RecommendationScheduler.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(getString(R.string.fuyu_recommendations))
            .setContentText(if (AppLockStore(this).enabled) getString(R.string.recommendation_notice_generic) else offer.title)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setContentIntent(pending).setAutoCancel(true).build()
        // The target must exist before the notification can be tapped.
        notices.record(offer, now)
        try { manager.notify(RecommendationScheduler.NOTIFICATION, notification) }
        catch (_: SecurityException) { notices.cancelOffer() }
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
