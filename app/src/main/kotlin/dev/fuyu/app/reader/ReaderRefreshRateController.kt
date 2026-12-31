// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Kotatsu-Redo ReaderRefreshRateController (7f8b37758c2c).
package dev.fuyu.app.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import android.app.Activity
import android.os.Build
import android.view.View
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun autoscrollRefreshRate(velocity: Float, peak: Float): Float {
    if (!velocity.isFinite() || velocity <= 0f || velocity > 160f || !peak.isFinite()) return 0f
    val nominal = peak.roundToInt().coerceAtLeast(60)
    val floor = when { velocity <= 24f -> 24f; velocity <= 36f -> 30f; velocity <= 60f -> 40f; else -> 60f }
    return (2..6).map { nominal.toFloat() / it }.filter {
        it >= floor - .5f && abs(it - it.roundToInt()) <= .05f
    }.minOrNull()?.roundToInt()?.toFloat() ?: 0f
}

internal class ReaderRefreshRateController(private val activity: Activity, private val view: View) : DefaultLifecycleObserver {
    private val display = if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
    private val mode = display?.mode
    private val sameSize = display?.supportedModes.orEmpty().filter { mode != null && it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
    private val peak = sameSize.maxOfOrNull { it.refreshRate } ?: 60f
    private val lower = (if (Build.VERSION.SDK_INT >= 31) mode?.alternativeRefreshRates?.toList().orEmpty() + listOfNotNull(mode?.refreshRate)
        else sameSize.map { it.refreshRate }).filter { it in 48f..62f }.minOrNull()
    private val originalRate = activity.window.attributes.preferredRefreshRate
    private val originalFrame = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
    private var touch = false
    private var scrolling = false
    private var auto = 0f
    private var resumed = false
    private var idle = false
    private val settle = Runnable { idle = true; apply() }
    fun touch(value: Boolean) { touch = value; interact() }
    fun scroll(value: Boolean) { scrolling = value; interact() }
    fun autoscroll(speed: Float) { auto = speed; interact() }
    private fun interact() {
        view.removeCallbacks(settle)
        idle = false
        apply()
        if (!touch && !scrolling && auto <= 0f) view.postDelayed(settle, 600)
    }
    private fun apply() {
        if (!resumed) return
        val hz = if (!touch && !scrolling && auto > 0f) autoscrollRefreshRate(auto, peak) else 0f
        if (Build.VERSION.SDK_INT >= 35) {
            view.requestedFrameRate = when {
                touch || scrolling -> View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                hz > 0f -> hz
                idle && peak > 65f -> View.REQUESTED_FRAME_RATE_CATEGORY_LOW
                else -> View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
            }
        } else if (Build.VERSION.SDK_INT >= 30 && peak > 65f && lower != null) {
            val target = if (!touch && !scrolling && (idle || auto > 0f)) lower else originalRate
            val attrs = activity.window.attributes
            if (attrs.preferredRefreshRate != target) { attrs.preferredRefreshRate = target; activity.window.attributes = attrs }
        }
    }
    override fun onResume(owner: LifecycleOwner) { resumed = true; interact() }
    override fun onPause(owner: LifecycleOwner) { resumed = false; reset() }
    override fun onDestroy(owner: LifecycleOwner) { reset() }
    fun reset() {
        view.removeCallbacks(settle)
        if (Build.VERSION.SDK_INT >= 35) view.requestedFrameRate = originalFrame
        val attrs = activity.window.attributes
        if (attrs.preferredRefreshRate != originalRate) { attrs.preferredRefreshRate = originalRate; activity.window.attributes = attrs }
    }
}

internal fun androidx.compose.ui.Modifier.readerRefreshTouches(controller: ReaderRefreshRateController?): androidx.compose.ui.Modifier =
    this.pointerInput(controller) {
        if (controller != null) awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            controller.touch(true)
            try {
                do {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val pressed = event.changes.any { it.pressed }
                } while (pressed)
            } finally { controller.touch(false) }
        }
    }
