// SPDX-License-Identifier: GPL-3.0-only
// Widget data and privacy behaviour adapted from Kotatsu-Redo's recent and shelf widgets.
package dev.fuyu.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dev.fuyu.app.MainActivity
import dev.fuyu.app.R
import dev.fuyu.app.lock.AppLockStore
import dev.fuyu.app.manga.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import java.io.File

internal data class WidgetConfig(val category: String = UNCATEGORIZED, val count: Int = 5)
internal class WidgetPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("fuyu_widgets", Context.MODE_PRIVATE)
    fun get(id: Int) = WidgetConfig(prefs.getString("category:$id", UNCATEGORIZED) ?: UNCATEGORIZED,
        prefs.getInt("count:$id", 5).coerceIn(1, 6))
    fun save(id: Int, config: WidgetConfig) {
        check(prefs.edit().putString("category:$id", config.category).putInt("count:$id", config.count.coerceIn(1, 6)).commit())
    }
    fun delete(id: Int) { prefs.edit().remove("category:$id").remove("count:$id").apply() }
}

internal fun widgetEntries(recent: Boolean, config: WidgetConfig, shelf: List<ShelfEntry>,
    categories: CategoryState, protected: Boolean): List<ShelfEntry> {
    if (protected) return emptyList()
    return if (recent) shelf.filter { it.lastRead > 0 }.sortedByDescending { it.lastRead }.take(config.count)
        else if (categories.categories.none { it.id == config.category }) emptyList()
        else shelf.filter { it.favorite && config.category in categories.membership(it.key) }
            .sortedByDescending { it.lastRead }.take(config.count)
}

abstract class FuyuWidgetProvider : AppWidgetProvider() {
    abstract val recent: Boolean
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        WidgetUpdater.scope.launch {
            try { WidgetUpdater.update(context.applicationContext, ids, recent) } finally { pending.finish() }
        }
    }
    override fun onDeleted(context: Context, ids: IntArray) {
        val prefs = WidgetPreferences(context)
        ids.forEach(prefs::delete)
    }
}
class RecentWidgetProvider : FuyuWidgetProvider() { override val recent = true }
class LibraryWidgetProvider : FuyuWidgetProvider() { override val recent = false }

internal object WidgetUpdater {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val publishing = Any()
    private var observing = false
    private var refreshJob: Job? = null
    @Synchronized fun observe(context: Context, repo: MangaRepository) {
        if (observing) return
        observing = true
        val app = context.applicationContext
        scope.launch {
            kotlinx.coroutines.flow.combine(repo.shelf.entries, repo.categories.state, repo.overrides.entries) { _, _, _ -> Unit }
                .collect { refresh(app) }
        }
    }
    private fun ids(context: Context, recent: Boolean): IntArray = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, if (recent) RecentWidgetProvider::class.java else LibraryWidgetProvider::class.java))

    private fun empty(context: Context, id: Int, recent: Boolean, protected: Boolean): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_fuyu)
        views.setTextViewText(R.id.widget_title, context.getString(if (recent) R.string.fuyu_widget_recent else R.string.fuyu_widget_library))
        views.setTextViewText(R.id.widget_empty, context.getString(if (protected) R.string.fuyu_locked else R.string.fuyu_widget_empty))
        views.setViewVisibility(R.id.widget_empty, android.view.View.VISIBLE)
        val configure = Intent(context, WidgetConfigurationActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .setData(Uri.parse("fuyu-widget-config://$id"))
        val pending = PendingIntent.getActivity(context, id, configure, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.widget_title, pending)
        return views
    }

    /** Immediately clear previously rendered data when protection is enabled. */
    fun hide(context: Context) = synchronized(publishing) {
        val manager = AppWidgetManager.getInstance(context)
        for (recent in listOf(true, false)) for (id in ids(context, recent))
            manager.updateAppWidget(id, empty(context, id, recent, true))
    }
    @Synchronized fun refresh(context: Context) {
        val app = context.applicationContext
        refreshJob?.cancel()
        if (AppLockStore(app).enabled) { hide(app); return }
        refreshJob = scope.launch {
            for (recent in listOf(true, false)) update(app, ids(app, recent), recent)
        }
    }

    private suspend fun thumbnail(context: Context, repo: MangaRepository, entry: ShelfEntry): Bitmap? {
        val folder = File(context.cacheDir, "widget_covers")
        val file = File(folder, "${mangaKey(entry.key, entry.cover.orEmpty())}.jpg")
        if (file.isFile) BitmapFactory.decodeFile(file.path)?.let { return it }
        val cover = repo.overrides.display(entry, repo.overrides.entries.value).cover ?: return null
        return try {
            val request = ImageRequest.Builder(context).data(cover).size(128, 192)
                .networkCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.READ_ONLY).build()
            val result = repo.coverLoader.execute(request) as? SuccessResult ?: return null
            val bitmap = result.image.toBitmap()
            val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * minOf(1f, 128f / bitmap.width, 192f / bitmap.height)).toInt().coerceAtLeast(1),
                (bitmap.height * minOf(1f, 128f / bitmap.width, 192f / bitmap.height)).toInt().coerceAtLeast(1), true)
            check(folder.exists() || folder.mkdirs())
            val temp = File.createTempFile("cover-", ".tmp", folder)
            try {
                temp.outputStream().use { check(scaled.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
                check(temp.renameTo(file))
            } finally { temp.delete() }
            folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(100).forEach { it.delete() }
            scaled
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    suspend fun update(context: Context, ids: IntArray, recent: Boolean) = mutex.withLock {
        val manager = AppWidgetManager.getInstance(context)
        val lock = AppLockStore(context)
        val repo = runCatching { GlobalContext.get().get<MangaRepository>() }.getOrNull()
        for (id in ids) {
            var views = empty(context, id, recent, lock.enabled)
            if (!lock.enabled && repo != null) {
                val config = WidgetPreferences(context).get(id)
                val entries = widgetEntries(recent, config, repo.shelf.entries.value, repo.categories.state.value, false)
                if (entries.isNotEmpty()) views.setViewVisibility(R.id.widget_empty, android.view.View.GONE)
                for ((index, entry) in entries.withIndex()) {
                    val row = RemoteViews(context.packageName, R.layout.widget_fuyu_row)
                    row.setTextViewText(R.id.widget_row_title, repo.overrides.display(entry, repo.overrides.entries.value).title)
                    val bitmap = thumbnail(context, repo, entry)
                    if (bitmap != null) row.setImageViewBitmap(R.id.widget_cover, bitmap)
                    else row.setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
                    val intent = Intent(context, MainActivity::class.java).setAction("dev.fuyu.app.OPEN_WIDGET")
                        .setData(Uri.parse("fuyu-widget://$id/$index/${entry.key}"))
                        .putExtra("source", entry.source).putExtra("mangaId", entry.id).putExtra("resume", recent)
                    val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    row.setOnClickPendingIntent(R.id.widget_row, pending)
                    views.addView(R.id.widget_rows, row)
                }
            }
            // The lock may have been enabled while a thumbnail was being decoded.
            synchronized(publishing) {
                if (lock.enabled) views = empty(context, id, recent, true)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
