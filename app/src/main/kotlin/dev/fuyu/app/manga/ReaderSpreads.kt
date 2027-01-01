// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

/** Each spread contains original chapter indices. A cover and landscape pages stand alone. */
internal fun readerSpreads(count: Int, wide: Set<Int> = emptySet()): List<List<Int>> {
    if (count <= 0) return emptyList()
    val result = mutableListOf(listOf(0))
    var index = 1
    while (index < count) {
        if (index in wide || index + 1 >= count || index + 1 in wide) {
            result += listOf(index)
            index++
        } else {
            result += listOf(index, index + 1)
            index += 2
        }
    }
    return result
}

internal fun spreadIndex(spreads: List<List<Int>>, page: Int): Int =
    spreads.indexOfFirst { page in it }.coerceAtLeast(0)

internal fun spreadStep(spreads: List<List<Int>>, page: Int, direction: Int): Int? =
    spreads.getOrNull(spreadIndex(spreads, page) + direction)?.firstOrNull()

internal fun einkRefreshDue(changes: Int, interval: Int): Boolean =
    changes > 0 && interval > 0 && changes % interval == 0
