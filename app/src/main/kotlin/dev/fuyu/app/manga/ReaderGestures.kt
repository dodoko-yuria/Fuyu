// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import kotlin.math.abs

// Keep double-tap recognition local to the reader. A single tap is committed only
// after this window expires, so a double tap never briefly opens the controls.
internal fun readerDoubleTapTimeout(systemTimeout: Long): Long = minOf(systemTimeout, 200L)

internal fun isReaderSecondTap(firstUp: Long, secondDown: Long, minimum: Long, timeout: Long): Boolean =
    secondDown - firstUp in minimum until timeout

private suspend fun AwaitPointerEventScope.readerUp(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (event.changes.any { it.id != down.id && it.pressed } ||
            change.isConsumed || change.isOutOfBounds(size, extendedTouchPadding) ||
            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
        ) return null
        if (change.changedToUp()) return change
        val finalEvent = awaitPointerEvent(PointerEventPass.Final)
        if (finalEvent.changes.any { it.isConsumed }) return null
    }
}

private suspend fun AwaitPointerEventScope.readerSecondDown(firstUp: PointerInputChange): PointerInputChange? {
    val timeout = readerDoubleTapTimeout(viewConfiguration.doubleTapTimeoutMillis)
    return withTimeoutOrNull(timeout) {
        var down: PointerInputChange
        do {
            down = awaitFirstDown()
        } while (!isReaderSecondTap(firstUp.uptimeMillis, down.uptimeMillis,
                viewConfiguration.doubleTapMinTimeMillis, timeout))
        down
    }
}

private suspend fun PointerInputScope.detectReaderTaps(
    onTap: (Offset) -> Unit,
    onDoubleTap: (Offset) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val up = readerUp(down) ?: return@awaitEachGesture
        up.consume()
        val secondDown = readerSecondDown(up)
        if (secondDown == null) {
            onTap(up.position)
        } else {
            secondDown.consume()
            val secondUp = readerUp(secondDown) ?: return@awaitEachGesture
            secondUp.consume()
            onDoubleTap(secondUp.position)
        }
    }
}

/** Two fingers transform the reader. A single finger remains available to the pager or list. */
internal fun Modifier.readerGestures(
    canPan: () -> Boolean,
    horizontalOnly: Boolean,
    onTouch: () -> Unit = {},
    onTransform: (Offset, Offset, Float) -> Unit,
    onTap: (Offset) -> Unit,
    onDoubleTap: (Offset) -> Unit,
): Modifier = composed {
    val latestPan by rememberUpdatedState(canPan)
    val transform by rememberUpdatedState(onTransform)
    val touch by rememberUpdatedState(onTouch)
    val tap by rememberUpdatedState(onTap)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touch()
            var transforming = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val count = event.changes.count { it.pressed }
                val centroid = event.calculateCentroid(useCurrent = false)
                val pan = event.calculatePan()
                val multi = count >= 2
                val singlePan = count == 1 && latestPan() &&
                    (!horizontalOnly || abs(pan.x) > abs(pan.y))
                if ((multi || transforming || singlePan) && centroid != Offset.Unspecified) {
                    if (multi || singlePan) {
                        transforming = true
                        transform(centroid, if (horizontalOnly && !multi) Offset(pan.x, 0f) else pan,
                            if (multi) event.calculateZoom().takeIf { it.isFinite() && it > 0f } ?: 1f else 1f)
                    }
                    if (transforming) event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }.pointerInput(Unit) {
        detectReaderTaps(onTap = { tap(it) }, onDoubleTap = { doubleTap(it) })
    }
}
