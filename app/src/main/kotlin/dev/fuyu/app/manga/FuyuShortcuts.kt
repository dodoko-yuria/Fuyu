// SPDX-License-Identifier: GPL-3.0-only
// Android shortcut lifecycle adapted from Kotatsu-Redo AppShortcutManager.
package dev.fuyu.app.manga

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dev.fuyu.app.MainActivity
import dev.fuyu.app.R
import dev.fuyu.app.lock.AppLockStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

internal fun shortcutAllowed(hideAdult: Boolean, rating: String?, sourceAdult: Boolean): Boolean =
    !hideAdult || (!sourceAdult && rating == "SAFE")

internal fun recentShortcutEntries(entries: List<ShelfEntry>, sources: Map<String, ParserMangaSource>,
    hideAdult: Boolean, limit: Int): List<ShelfEntry> = entries.asSequence()
    .filter { it.lastRead > 0 && (sources[it.source] != null || it.source == LocalMangaSource.name) &&
        shortcutAllowed(hideAdult, it.contentRating, sources[it.source]?.contentType == ContentType.HENTAI) }
    .sortedWith(compareByDescending<ShelfEntry> { it.lastRead }.thenBy { it.key }).take(limit.coerceAtLeast(0)).toList()

internal data class ShortcutTarget(val type: String, val source: String, val entry: ShelfEntry? = null,
    val requireShelf: Boolean = false) {
    fun json() = JSONObject().put("type", type).put("source", source)
        .put("entry", entry?.json()).put("requireShelf", requireShelf)
    companion object {
        fun from(o: JSONObject) = ShortcutTarget(o.getString("type"), o.getString("source"),
            o.optJSONObject("entry")?.let { ShelfEntry.from(it) }, o.optBoolean("requireShelf"))
    }
}

internal object FuyuShortcuts {
    const val ACTION = "dev.fuyu.app.OPEN_SHORTCUT"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private var observing = false
    private fun prefs(context: Context) = context.getSharedPreferences("fuyu_shortcuts", Context.MODE_PRIVATE)
    private fun targets(context: Context) = context.getSharedPreferences("fuyu_shortcut_targets", Context.MODE_PRIVATE)
    fun showRecent(context: Context) = prefs(context).getBoolean("recent", true)
    fun hideAdult(context: Context) = prefs(context).getBoolean("hideAdult", true)
    fun configure(context: Context, recent: Boolean, hideAdult: Boolean) {
        prefs(context).edit().putBoolean("recent", recent).putBoolean("hideAdult", hideAdult).apply()
        refresh(context)
    }
    fun target(context: Context, id: String): ShortcutTarget? = runCatching {
        require(id.length <= 100 && (id.startsWith("manga:") || id.startsWith("source:") || id.startsWith("recent:")))
        targets(context).getString(id, null)?.let { ShortcutTarget.from(JSONObject(it)) }
    }.getOrNull()
    private fun save(context: Context, id: String, target: ShortcutTarget) =
        targets(context).edit().putString(id, target.json().toString()).commit()
    private fun manager(context: Context) = context.getSystemService(ShortcutManager::class.java)
    private fun intent(context: Context, id: String) = Intent(context, MainActivity::class.java).setAction(ACTION)
        .setData(Uri.parse("fuyu-shortcut://open/" + Uri.encode(id)))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    private fun genericIcon(context: Context) = Icon.createWithResource(context, R.mipmap.ic_launcher)
    private fun neutral(context: Context, id: String) = ShortcutInfo.Builder(context, id)
        .setShortLabel(context.getString(R.string.app_name)).setIcon(genericIcon(context))
        .setIntent(intent(context, id)).build()

    private suspend fun icon(context: Context, repository: MangaRepository, entry: ShelfEntry, allowNetwork: Boolean): Icon {
        val fallback = genericIcon(context)
        val cover = repository.overrides.display(entry, repository.overrides.entries.value).cover ?: return fallback
        return try {
            val request = ImageRequest.Builder(context).data(cover).size(128, 128)
                .networkCachePolicy(if (allowNetwork) CachePolicy.ENABLED else CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.READ_ONLY).build()
            val image = (repository.coverLoader.execute(request) as? SuccessResult)?.image?.toBitmap() ?: return fallback
            val scale = minOf(1f, 128f / image.width, 128f / image.height)
            val bitmap = Bitmap.createScaledBitmap(image, (image.width * scale).toInt().coerceAtLeast(1),
                (image.height * scale).toInt().coerceAtLeast(1), true)
            Icon.createWithBitmap(bitmap)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { fallback }
    }
    private fun allowed(context: Context, source: ParserMangaSource?, entry: ShelfEntry) =
        (source != null || entry.source == LocalMangaSource.name) &&
            shortcutAllowed(hideAdult(context), entry.contentRating, source?.contentType == ContentType.HENTAI)
    private suspend fun info(context: Context, repo: MangaRepository, id: String, target: ShortcutTarget,
        allowNetwork: Boolean = false): ShortcutInfo {
        if (AppLockStore(context).enabled) return neutral(context, id)
        val source = repo.sources.find { it.name == target.source }
        if (source == null && target.source != LocalMangaSource.name) return neutral(context, id)
        val entry = target.entry
        if (entry != null && !allowed(context, source, entry)) return neutral(context, id)
        val label = (entry?.let { repo.overrides.display(it, repo.overrides.entries.value).title } ?: source?.title.orEmpty())
            .trim().take(40).ifBlank { context.getString(R.string.app_name) }
        val picture = if (entry != null) icon(context, repo, entry, allowNetwork) else genericIcon(context)
        if (AppLockStore(context).enabled) return neutral(context, id)
        return ShortcutInfo.Builder(context, id).setShortLabel(label).setIcon(picture).setIntent(intent(context, id)).build()
    }
    suspend fun pinManga(context: Context, repo: MangaRepository, manga: Manga): Boolean = withContext(Dispatchers.IO) {
        val entry = (repo.shelf.entries.value.find { it.key == mangaKey(manga.source.name, manga.id) }
            ?: ShelfEntry.from(manga, false, 0)).let { it.copy(contentRating = manga.contentRating?.name ?: it.contentRating) }
        val source = repo.sources.find { it.name == entry.source }
        if (!allowed(context, source, entry)) return@withContext false
        pin(context, repo, "manga:" + entry.key, ShortcutTarget("manga", entry.source, entry, entry.favorite || entry.lastRead > 0))
    }
    suspend fun pinSource(context: Context, repo: MangaRepository, source: ParserMangaSource): Boolean = withContext(Dispatchers.IO) {
        if (hideAdult(context) && source.contentType == ContentType.HENTAI) return@withContext false
        pin(context, repo, "source:" + mangaKey(source.name), ShortcutTarget("source", source.name))
    }
    private suspend fun pin(context: Context, repo: MangaRepository, id: String, target: ShortcutTarget): Boolean {
        val manager = manager(context) ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        return try {
            val shortcut = info(context, repo, id, target, allowNetwork = true)
            if (!save(context, id, target)) false
            else manager.requestPinShortcut(shortcut, null)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }
    @Synchronized fun observe(context: Context, repo: MangaRepository) {
        if (observing) return
        observing = true
        val app = context.applicationContext
        scope.launch {
            kotlinx.coroutines.flow.combine(repo.shelf.entries, repo.overrides.entries) { _, _ -> Unit }.collect { refresh(app) }
        }
    }
    @Synchronized fun refresh(context: Context) {
        val app = context.applicationContext
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(150)
            val repo = runCatching { org.koin.core.context.GlobalContext.get().get<MangaRepository>() }.getOrNull() ?: return@launch
            val manager = manager(app) ?: return@launch
            try {
                val pinned = manager.pinnedShortcuts.mapNotNull { item -> target(app, item.id)?.let { item.id to it } }
                if (AppLockStore(app).enabled) {
                    manager.removeAllDynamicShortcuts()
                    val ids = manager.pinnedShortcuts.map { it.id }
                    if (ids.isNotEmpty()) manager.updateShortcuts(ids.map { neutral(app, it) })
                    return@launch
                }
                val updates = pinned.map { (id, t) ->
                    val source = repo.sources.find { it.name == t.source }
                    val current = t.entry?.let { old -> repo.shelf.entries.value.find { it.key == old.key } ?: old }
                    if (source == null && t.source != LocalMangaSource.name || current != null && (!allowed(app, source, current) ||
                        t.requireShelf && repo.shelf.entries.value.none { it.key == current.key })) neutral(app, id)
                    else info(app, repo, id, t.copy(entry = current))
                }
                val recent = if (showRecent(app)) recentShortcutEntries(repo.shelf.entries.value,
                    repo.sources.associateBy { it.name }, hideAdult(app), manager.maxShortcutCountPerActivity) else emptyList()
                val dynamic = recent.map { entry ->
                    val id = "recent:" + entry.key
                    val t = ShortcutTarget("recent", entry.source, entry, true)
                    save(app, id, t)
                    info(app, repo, id, t)
                }
                ensureActive()
                if (AppLockStore(app).enabled) {
                    manager.removeAllDynamicShortcuts()
                    if (pinned.isNotEmpty()) manager.updateShortcuts(pinned.map { neutral(app, it.first) })
                } else {
                    if (updates.isNotEmpty()) manager.updateShortcuts(updates)
                    manager.setDynamicShortcuts(dynamic)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Launcher may rate-limit updates. */ }
        }
    }
    fun hide(context: Context) {
        val manager = manager(context) ?: return
        runCatching {
            manager.removeAllDynamicShortcuts()
            val ids = manager.pinnedShortcuts.map { it.id }
            if (ids.isNotEmpty()) manager.updateShortcuts(ids.map { neutral(context, it) })
        }
    }
}
