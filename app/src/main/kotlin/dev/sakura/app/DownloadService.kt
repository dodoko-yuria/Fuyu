package dev.sakura.app

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dev.sakura.app.data.ChapterDownloads
import dev.sakura.app.data.DownloadProgress
import dev.sakura.app.data.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Служба скачивания: пока идёт очередь глав, держит процесс живым (иначе Android может прервать скачивание
 * при свёрнутом приложении) и показывает прогресс. Сама загрузка выполняется в [ChapterDownloads], здесь только слежение.
 */
class DownloadService : Service() {
    private val downloads: ChapterDownloads by inject()
    private val notifier: Notifier by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, Notifier.ID_DOWNLOAD, notifier.downloadProgress(DownloadProgress()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (job?.isActive != true) {
            job = scope.launch {
                downloads.progress.collect { p ->
                    if (p.total == 0 || p.finished) {
                        if (p.total > 0) notifier.downloadDone(p)
                        stopSelf()
                        return@collect
                    }
                    notifier.updateDownload(p)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.stopForSystemTimeout()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
}
