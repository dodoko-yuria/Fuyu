// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.lock

import org.junit.Assert.*
import org.junit.Test

class AccessPolicyTest {
    @Test fun repeatedFailuresAreThrottledAndBounded() {
        var throttle = PinThrottle()
        repeat(4) { throttle = throttle.failed(1000); assertEquals(0L, throttle.delayMillis(1000)) }
        throttle = throttle.failed(1000)
        assertEquals(30_000L, throttle.delayMillis(1000))
        assertEquals(0L, throttle.delayMillis(31_000))
        repeat(30) { throttle = throttle.failed(1000) }
        assertEquals(PinThrottle.MAX_DELAY, throttle.delayMillis(1000))
        assertEquals(0L, PinThrottle().delayMillis(1000))
    }

    @Test fun externalActionWaitsForUnlockAndIsConsumedOnce() {
        val slot = DeferredActionSlot<String>()
        slot.offer(1, "link")
        assertNull(slot.take(1, false))
        assertEquals("link", slot.peek())
        assertNull(slot.take(2, true))
        assertEquals("link", slot.take(1, true))
        assertNull(slot.take(1, true))
        slot.offer(1, "link")
        assertNull(slot.peek())
        slot.offer(2, "widget")
        assertEquals("widget", slot.take(2, true))
    }
}
