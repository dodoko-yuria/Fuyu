// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koitharu.kotatsu.parsers.model.Manga

internal data class DetailsKey(val source: String, val id: Long, val session: String)

internal sealed interface DetailsEvent {
    data class Loading(val key: DetailsKey) : DetailsEvent
    data class Ready(val key: DetailsKey, val manga: Manga, val refreshing: Boolean) : DetailsEvent
    data class FailedRefresh(val error: Exception) : DetailsEvent
}

/** Resolves the session before publishing any cached title to the UI. */
internal class MangaDetailsLoader(
    private val session: suspend (Manga) -> String,
    private val snapshot: suspend (Manga) -> DetailsSnapshot?,
    private val fetch: suspend (Manga, Boolean) -> Manga,
    private val online: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(
        manga: Manga, force: Boolean, previous: Pair<DetailsKey, Manga>?,
        publish: (DetailsEvent) -> Unit,
    ) {
        val key = DetailsKey(manga.source.name, manga.id, session(manga))
        val cached = snapshot(manga)?.takeIf { it.manga.source.name == key.source && it.manga.id == key.id }
        currentCoroutineContext().ensureActive()
        if (session(manga) != key.session) throw SourceSessionChanged()
        currentCoroutineContext().ensureActive()
        val usable = cached?.manga ?: previous?.takeIf { it.first == key }?.second
        if (usable != null) {
            val fresh = cached?.fresh(clock(), DETAILS_FRESH_MS) == true
            val refreshing = force || (!fresh && online())
            publish(DetailsEvent.Ready(key, usable, refreshing))
            if (!refreshing) return
        } else {
            publish(DetailsEvent.Loading(key))
        }
        try {
            val result = fetch(manga, force || usable != null)
            currentCoroutineContext().ensureActive()
            if (session(manga) != key.session) throw SourceSessionChanged()
            currentCoroutineContext().ensureActive()
            require(result.source.name == key.source && result.id == key.id)
            publish(DetailsEvent.Ready(key, result, false))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (usable == null || e is SourceSessionChanged) throw e
            currentCoroutineContext().ensureActive()
            publish(DetailsEvent.FailedRefresh(e))
        }
    }
}
