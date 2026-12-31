// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.fuyu.app.reader.erase.EraseGestureDetector
import kotlin.math.abs

/** Observe scrubbing without claiming ordinary swipes, taps or two-finger transforms. */
internal fun Modifier.readerGestures(
    canPan: () -> Boolean,
    horizontalOnly: Boolean,
    onTouch: () -> Unit = {},
    onTransform: (Offset, Offset, Float) -> Unit,
    onTap: (Offset) -> Unit,
    onErase: ((Rect) -> Unit)? = null,
): Modifier = composed {
    val latestPan by rememberUpdatedState(canPan)
    val transform by rememberUpdatedState(onTransform)
    val touch by rememberUpdatedState(onTouch)
    val tap by rememberUpdatedState(onTap)
    val erase by rememberUpdatedState(onErase)
    val stroke = with(LocalDensity.current) { 24.dp.toPx() }
    this.pointerInput(stroke) {
        val detector = EraseGestureDetector(stroke)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touch()
            detector.onDown(down.position.x, down.position.y, down.uptimeMillis)
            var left = down.position.x; var right = left
            var top = down.position.y; var bottom = top
            var eraseAllowed = erase != null && !latestPan()
            var recognized = false
            var transforming = false
            var pressed: Boolean
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val count = event.changes.count { it.pressed }
                pressed = count > 0
                if (count > 1 || latestPan() || transforming) { eraseAllowed = false; detector.onExtraPointer() }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (eraseAllowed && change != null && change.pressed) {
                    val p = change.position
                    left = minOf(left, p.x); right = maxOf(right, p.x)
                    top = minOf(top, p.y); bottom = maxOf(bottom, p.y)
                    recognized = detector.onMove(p.x, p.y, change.uptimeMillis) == EraseGestureDetector.Phase.RECOGNIZED
                }
                if (eraseAllowed && recognized) {
                    event.changes.forEach { it.consume() }
                } else {
                    val centroid = event.calculateCentroid(useCurrent = false)
                    val pan = event.calculatePan()
                    val multi = count >= 2
                    val singlePan = count == 1 && latestPan() && (!horizontalOnly || abs(pan.x) > abs(pan.y))
                    if ((multi || transforming || singlePan) && centroid != Offset.Unspecified) {
                        if (multi || singlePan) {
                            transforming = true
                            transform(centroid, if (horizontalOnly && !multi) Offset(pan.x, 0f) else pan,
                                if (multi) event.calculateZoom().takeIf { it.isFinite() && it > 0f } ?: 1f else 1f)
                        }
                        if (transforming) event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                    }
                }
            } while (pressed)
            if (eraseAllowed && recognized) erase?.invoke(Rect(left, top, maxOf(left + 1f, right), maxOf(top + 1f, bottom)))
            detector.onUpOrCancel()
        }
    }.pointerInput(Unit) {
        detectTapGestures(onTap = { tap(it) })
    }
}
