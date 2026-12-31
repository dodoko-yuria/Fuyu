// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import kotlin.math.abs

/** Observe transforms without claiming ordinary scrolls or taps. */
internal fun Modifier.readerGestures(
    canPan: () -> Boolean,
    horizontalOnly: Boolean,
    onTouch: () -> Unit = {},
    onTransform: (Offset, Offset, Float) -> Unit,
    onTap: (Offset) -> Unit,
): Modifier = composed {
    val latestPan by rememberUpdatedState(canPan)
    val transform by rememberUpdatedState(onTransform)
    val touch by rememberUpdatedState(onTouch)
    val tap by rememberUpdatedState(onTap)
    this.pointerInput(horizontalOnly) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touch()
            var transforming = false
            var pressed: Boolean
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val count = event.changes.count { it.pressed }
                pressed = count > 0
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
            } while (pressed)
        }
    }.pointerInput(Unit) { detectTapGestures(onTap = { tap(it) }) }
}
