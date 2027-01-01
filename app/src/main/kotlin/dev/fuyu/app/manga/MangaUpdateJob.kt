// SPDX-License-Identifier: GPL-3.0-only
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
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.fuyu.app.MainActivity
import dev.fuyu.app.R
import dev.fuyu.app.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.core.context.GlobalContext
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.util.concurrent.TimeUnit

internal data class UpdateCheckResult(val updated: Int, val failed: Int)

internal fun eligibleForUpdate(entry: ShelfEntry, prefs: ReaderPreferences): Boolean =
    (!prefs.skipRead || entry.chapterCount == 0 || entry.completedChapters.size < entry.chapterCount) &&
        (!prefs.skipCompleted || entry.publicationState != org.koitharu.kotatsu.parsers.model.MangaState.FINISHED.name)

internal suspend fun MangaRepository.checkLibraryUpdates(p: ReaderPreferences): UpdateCheckResult = coroutineScope {
    val slots = Semaphore(3)
    val entries = shelf.entries.value.filter { entry ->
        entry.favorite && categories.state.value.shouldTrack(entry.key) &&
            entry.source !in p.excludedSources &&
            categories.state.value.membership(entry.key).none { it in p.excludedCategories } &&
            eligibleForUpdate(entry, p)
    }
    val results = entries.map { entry -> async(Dispatchers.IO) {
        slots.withPermit {
            try {
                val manga = restore(entry) ?: error("Source unavailable")
                val source = manga.source as? ParserMangaSource ?: return@withPermit -1
                if (!sourceSelection.isEnabled(source)) return@withPermit 0
                val disabled = sourceConfigKeys(source).filterIsInstance<ConfigKey.DisableUpdateChecking>()
                    .any { sourcePreferences.value(source, it) == true }
                if (disabled) return@withPermit 0
                // Scheduled checks must always ask the source for new chapters.
                val details = details(manga, force = true)
                val count = details.chapters.orEmpty().distinctBy { it.id }.size
                if (p.skipCompleted && details.state == org.koitharu.kotatsu.parsers.model.MangaState.FINISHED) {
                    staleTracks.success(entry.key, details, false)
                    if (p.updateMetadata) shelf.refresh(details)
                    shelf.updateCount(entry.key, count, details.state?.name)
                    return@withPermit 0
                }
                downloadNewChapters(details, entry, p)
                val added = if (entry.chapterCount > 0) (count - entry.chapterCount).coerceAtLeast(0) else 0
                staleTracks.success(entry.key, details, added > 0)
                if (added > 0) updates.add(entry.key, added)
                if (p.updateMetadata) shelf.refresh(details)
                shelf.updateCount(entry.key, count, details.state?.name)
                if (added > 0) 1 else 0
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { -1 }
        }
    } }.awaitAll()
    UpdateCheckResult(results.count { it > 0 }, results.count { it < 0 })
}

internal object MangaUpdateScheduler {
    private const val PERIODIC = 84301
    private const val STARTUP = 84302
    fun schedule(context: Context, prefs: ReaderPreferences, startup: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (prefs.updateHours == 0) { scheduler.cancel(PERIODIC); scheduler.cancel(STARTUP); return }
        val id = if (prefs.updateHours == -1) STARTUP else PERIODIC
        // Starting a process for an existing job must not cancel or postpone that job.
        if (startup && scheduler.getPendingJob(id) != null) return
        if (!startup) { scheduler.cancel(PERIODIC); scheduler.cancel(STARTUP) }
        if (prefs.updateHours == -1 && !startup) return
        val builder = JobInfo.Builder(id, ComponentName(context, MangaUpdateJob::class.java))
            .setPersisted(id == PERIODIC).setRequiresCharging(prefs.updateCharging)
        if (prefs.updateWifi && Build.VERSION.SDK_INT >= 28) {
            val request = NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (prefs.updateUnmetered) request.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            builder.setRequiredNetwork(request.build())
        } else builder.setRequiredNetworkType(if (prefs.updateUnmetered)
            JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
        if (id == PERIODIC) builder.setPeriodic(TimeUnit.HOURS.toMillis(prefs.updateHours.toLong()))
        else builder.setMinimumLatency(1000)
        runCatching { scheduler.schedule(builder.build()) }
    }
}

class MangaUpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            var retry = false
            try {
                val repository = GlobalContext.get().get<MangaRepository>()
                val prefs = repository.readerPreferences.get()
                if (prefs.updateHours != 0 && !networkAllowed(prefs)) {
                    retry = true
                } else if (prefs.updateHours != 0) {
                    val result = repository.checkLibraryUpdates(prefs)
                    retry = result.failed > 0 && result.updated == 0
                    if (result.updated > 0 && prefs.updateNotifications) notifyUpdates(result.updated)
                    if (prefs.updateNotifications) {
                        val stale = repository.staleTracks.pending()
                        if (stale.isNotEmpty() && notifyUpdates(stale.size, stale = true))
                            repository.staleTracks.notified(stale)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { retry = true }
            finally { if (isActive) jobFinished(params, retry) }
        }
        return true
    }
    private fun networkAllowed(prefs: ReaderPreferences): Boolean {
        val manager = getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (!prefs.updateWifi || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) &&
            (!prefs.updateUnmetered || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }
    private fun notifyUpdates(count: Int, stale: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = getSystemService(NotificationManager::class.java) ?: return false
        val channel = "library_updates"
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(channel, uiText(R.string.fuyu_updates), NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(this, MainActivity::class.java).setAction("dev.fuyu.app.OPEN_UPDATES")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(this, if (stale) 1 else 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, channel).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(uiText(if (stale) R.string.stale_title else R.string.fuyu_updates))
            .setContentText(uiText(if (stale) R.string.stale_count else R.string.update_notification_count, count))
            .setContentIntent(pending).setAutoCancel(true).build()
        return runCatching { manager.notify(if (stale) 84302 else 84301, notification); true }.getOrDefault(false)
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
