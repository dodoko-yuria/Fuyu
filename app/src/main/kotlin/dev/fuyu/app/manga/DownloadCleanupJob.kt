// SPDX-License-Identifier: GPL-3.0-only
// One persisted job performs the cleanup described by Kotatsu-Redo's cleanup worker.
package dev.fuyu.app.manga

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

internal object DownloadCleanupScheduler {
    private const val ID = 0x46555943
    fun schedule(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) { scheduler.cancel(ID); return }
        if (scheduler.getPendingJob(ID) != null) return
        val job = JobInfo.Builder(ID, ComponentName(context, DownloadCleanupJob::class.java))
            .setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(24)).build()
        scheduler.schedule(job)
    }
}

class DownloadCleanupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        running = scope.launch {
            try {
                val repo = GlobalContext.get().get<MangaRepository>()
                if (repo.readerPreferences.get().autoCleanup) repo.runCleanup(automatic = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep the index and retry at the next scheduled run. */ }
            finally {
                if (isActive) withContext(Dispatchers.Main) { jobFinished(params, false) }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return MangaReaderPreferences(this).get().autoCleanup
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
