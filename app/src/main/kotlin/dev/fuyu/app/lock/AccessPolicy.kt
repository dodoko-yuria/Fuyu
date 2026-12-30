// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.lock

internal data class PinThrottle(val failures: Int = 0, val until: Long = 0) {
    fun delayMillis(now: Long) = (until - now).coerceIn(0, MAX_DELAY)
    fun failed(now: Long): PinThrottle {
        val count = (failures + 1).coerceAtMost(30)
        val delay = if (count < 5) 0L else (30_000L shl (count - 5).coerceAtMost(5)).coerceAtMost(MAX_DELAY)
        return PinThrottle(count, now + delay)
    }
    companion object { const val MAX_DELAY = 15 * 60 * 1000L }
}

/** A pending external action can be taken once, after access is granted. */
internal class DeferredActionSlot<T> {
    private var pending: Pair<Long, T>? = null
    private var consumed: Long? = null
    fun offer(id: Long, value: T) { if (id != consumed && id != pending?.first) pending = id to value }
    fun peek(): T? = pending?.second
    fun take(id: Long, unlocked: Boolean): T? {
        val item = pending ?: return null
        if (!unlocked || item.first != id) return null
        pending = null
        consumed = id
        return item.second
    }
}
