package dev.sakura.app.data

import dev.sakura.app.uiText
import dev.sakura.app.R

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Прогресс скачивания глав: сколько поставлено в очередь, сколько готово и сколько не удалось. */
data class DownloadProgress(val total: Int = 0, val done: Int = 0, val failed: Int = 0) {
    val finished: Boolean get() = total > 0 && done + failed >= total
}

/** Уведомления приложения: скачивание глав и перевод. Без разрешения на уведомления молча ничего не делает. */
class Notifier(context: Context, private val theme: AppThemePrefs) {
    private val ctx = context.applicationContext
    private val manager = NotificationManagerCompat.from(ctx)

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_DOWNLOADS, uiText(R.string.ui_003), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_TRANSLATE, uiText(R.string.ui_004), NotificationManager.IMPORTANCE_LOW))
        }
    }

    fun libraryUpdated(count: Int) {
        if (!canNotify()) return
        val channel = "library_updates"
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(channel, uiText(R.string.feed_updates), NotificationManager.IMPORTANCE_DEFAULT))
        runCatching {
            notify(5301, builder(channel)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(uiText(R.string.feed_updates))
                .setContentText(uiText(R.string.ui_201, count))
                .setContentIntent(openApp()).setAutoCancel(true).build())
        }
    }

    private fun builder(channel: String) = NotificationCompat.Builder(ctx, channel)
        .setColor(runCatching { dev.sakura.app.ui.notificationAccent(ctx, theme) }.getOrDefault(theme.accent.value))

    private fun openApp(): PendingIntent? {
        val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return null
        return PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(id: Int, notification: Notification) = notify(null, id, notification)

    private fun notify(tag: String?, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        try { manager.notify(tag, id, notification) }
        catch (error: SecurityException) { dev.sakura.plugin.AppLog.w("notifications", "Notification permission is unavailable", error) }
    }

    /** Уведомление о ходе скачивания; служба показывает его как постоянное (foreground). */
    fun downloadProgress(p: DownloadProgress): Notification =
        builder(CH_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(uiText(R.string.ui_003))
            .setContentText(uiText(R.string.ui_005, p.done + p.failed, p.total) + if (p.failed > 0) uiText(R.string.ui_006, p.failed) else "")
            .setProgress(p.total, p.done + p.failed, p.total == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp())
            .build()

    fun updateDownload(p: DownloadProgress) {
        if (canNotify()) runCatching { notify(ID_DOWNLOAD, downloadProgress(p)) }
    }

    fun downloadDone(p: DownloadProgress) {
        if (!canNotify()) return
        val text = uiText(R.string.ui_007, p.done) + if (p.failed > 0) uiText(R.string.ui_008, p.failed) else ""
        runCatching {
            notify(
                ID_DOWNLOAD_DONE,
                builder(CH_DOWNLOADS)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(uiText(R.string.ui_009))
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build(),
            )
        }
    }

    /** Ход перевода главы. total = 0 означает «подготовка». */
    fun translateProgress(done: Int, total: Int, title: String = uiText(R.string.ui_010), what: String = uiText(R.string.ui_011), chapter: String? = null) {
        if (!canNotify()) return
        runCatching {
            notify(
                chapter?.let { it.hashCode().toString() }, ID_TRANSLATE,
                builder(CH_TRANSLATE)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(title)
                    .setContentText(if (total == 0) uiText(R.string.ui_012) else uiText(R.string.ui_013, what, done, total))
                    .setProgress(total, done, total == 0)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .setContentIntent(openApp())
                    .build(),
            )
        }
    }

    fun translateDone(ok: Boolean, message: String? = null, chapter: String? = null) {
        if (!canNotify()) return
        runCatching {
            notify(
                chapter?.let { it.hashCode().toString() }, ID_TRANSLATE,
                builder(CH_TRANSLATE)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle(if (ok) uiText(R.string.ui_014) else uiText(R.string.ui_015))
                    .setContentText(message ?: if (ok) uiText(R.string.ui_016) else uiText(R.string.ui_017))
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build(),
            )
        }
    }

    fun cancelTranslate(chapter: String) { manager.cancel(chapter.hashCode().toString(), ID_TRANSLATE) }
    fun cancelTranslateQueue() { manager.cancel(ID_TRANSLATE) }

    companion object {
        const val CH_DOWNLOADS = "downloads"
        const val CH_TRANSLATE = "translate"
        const val ID_DOWNLOAD = 101
        const val ID_DOWNLOAD_DONE = 102
        const val ID_TRANSLATE = 103
    }
}
