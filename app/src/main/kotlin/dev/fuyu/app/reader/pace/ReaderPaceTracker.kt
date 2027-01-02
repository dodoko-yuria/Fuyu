// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Kotatsu-Redo ReadingPaceTracker and PaceStore (7f8b37758c2c).
package dev.fuyu.app.reader.pace

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ReaderPaceStatus(val webtoon: PaceReading, val paged: PaceReading)

internal class ReaderPaceTracker(context: Context, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val prefs = context.applicationContext.roomPreferences("reader_pace")
    private val estimator = PaceEstimator(PaceCodec.decodeWebtoon(prefs.getString("webtoon", null)),
        PaceCodec.decodePaged(prefs.getString("paged", null)))
    private var running = false
    private var revision = estimator.revision
    private fun status() = ReaderPaceStatus(
        AutoscrollPace.reading(estimator.webtoonRate, estimator.isWebtoonReady, estimator.webtoonData.size, PaceEstimator.READY_WINDOWS),
        AutoscrollPace.reading(estimator.pagedSeconds, estimator.isPagedReady, estimator.pagedData.size, PaceEstimator.READY_STAYS))
    private val _status = MutableStateFlow(status())
    val state = _status.asStateFlow()

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        estimator.setClockRunning(value, now())
    }
    fun scroll(delta: Float, width: Float, height: Float, chapter: Long) {
        if (!running || width <= 0f || height <= 0f) return
        estimator.onChapterChanged(chapter)
        estimator.onScroll(now(), (delta / width).toDouble(), (height / width).toDouble())
        publish()
    }
    fun page(chapter: Long, index: Int) { estimator.onPageShown(now(), chapter, index); publish() }
    private fun publish() {
        if (revision == estimator.revision) return
        revision = estimator.revision
        prefs.edit().putString("webtoon", PaceCodec.encodeWebtoon(estimator.webtoonData))
            .putString("paged", PaceCodec.encodePaged(estimator.pagedData)).apply()
        _status.value = status()
    }
}
