// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.fuyu.app.R
import dev.fuyu.app.manga.LibraryCategory
import dev.fuyu.app.uiText
import kotlin.math.roundToInt

internal val CategoryHandleWidth = 56.dp

private data class CategoryDrag(
    val category: LibraryCategory,
    val index: Int,
    val touchY: Float,
    val grabOffset: Float,
    val height: Int,
) {
    val top get() = touchY - grabOffset
    val center get() = top + height / 2f
}

@Composable
internal fun CategoryOrderList(
    categories: List<LibraryCategory>,
    onMove: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
    rowContent: @Composable RowScope.(LibraryCategory) -> Unit,
) {
    Column(modifier) {
        categories.firstOrNull { it.system }?.let { system ->
            CategoryOrderRow(system = true, handle = null) { rowContent(system) }
        }
        MovableCategoryOrderList(categories.filterNot { it.system }, onMove, Modifier.weight(1f), rowContent)
    }
}

@Composable
private fun MovableCategoryOrderList(
    categories: List<LibraryCategory>,
    onMove: (String, Int) -> Unit,
    modifier: Modifier,
    rowContent: @Composable RowScope.(LibraryCategory) -> Unit,
) {
    val listState = rememberLazyListState()
    val move by rememberUpdatedState(onMove)
    var drag by remember(categories) { mutableStateOf<CategoryDrag?>(null) }
    val draggedCategory by remember(categories) { derivedStateOf { drag?.category } }
    var preview by remember(categories) { mutableStateOf(categories) }
    val originalIndices = remember(categories) { categories.withIndex().associate { it.value.id to it.index } }
    val edgePx = with(LocalDensity.current) { 56.dp.toPx() }

    // Use the current measured row midpoints, including rows with wrapped names.
    fun updatePreview() {
        val current = drag ?: return
        val target = listState.layoutInfo.crossedCategory(current, preview) ?: return
        preview = preview.toMutableList().apply { add(target, removeAt(current.index)) }
        drag = current.copy(index = target)
    }

    LaunchedEffect(draggedCategory?.id, edgePx) {
        var lastFrame = 0L
        while (drag != null) {
            val now = withFrameNanos { it }
            val frameMillis = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1_000_000f).coerceAtMost(32f)
            lastFrame = now
            val current = drag ?: break
            val info = listState.layoutInfo
            val edge = edgePx.coerceAtMost((info.viewportEndOffset - info.viewportStartOffset) / 3f)
            if (edge > 0f) {
                val fromTop = current.touchY - info.viewportStartOffset
                val fromBottom = info.viewportEndOffset - current.touchY
                val speed = ((edge - fromBottom).coerceIn(0f, edge) - (edge - fromTop).coerceIn(0f, edge)) / edge
                if (speed != 0f) listState.scrollBy(speed * edgePx * frameMillis / 65f)
            }
            updatePreview()
        }
    }

    Box(modifier.clipToBounds()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
            items(preview, key = { it.id }) { category ->
                val lifted = draggedCategory?.id == category.id
                val index = originalIndices[category.id] ?: -1
                val up = uiText(R.string.category_move_up)
                val down = uiText(R.string.category_move_down)
                val actions = if (categories.size < 2) emptyList() else buildList {
                    if (index > 0) add(CustomAccessibilityAction(up) {
                        move(category.id, -1)
                        true
                    })
                    if (index in 0 until categories.lastIndex) add(CustomAccessibilityAction(down) {
                        move(category.id, 1)
                        true
                    })
                }
                val label = uiText(R.string.category_drag_hint)
                CategoryOrderRow(
                    modifier = Modifier.animateItem().graphicsLayer { alpha = if (lifted) 0f else 1f },
                    system = category.system,
                    handle = actions.takeIf { it.isNotEmpty() }?.let {
                        Modifier.clearAndSetSemantics {
                            contentDescription = label
                            customActions = it
                        }
                    },
                ) { rowContent(category) }
            }
        }
        draggedCategory?.let { category ->
            Surface(
                modifier = Modifier.zIndex(1f)
                    .offset { IntOffset(0, drag?.top?.roundToInt() ?: 0) }
                    .clearAndSetSemantics {},
                color = MaterialTheme.colorScheme.surfaceVariant,
                shadowElevation = 4.dp,
            ) {
                CategoryOrderRow(system = false, handle = Modifier) { rowContent(category) }
            }
        }
        if (categories.size > 1) {
            // This sibling owns touches over the handles even when a dragged item leaves the visible list.
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .zIndex(2f)
                    .width(CategoryHandleWidth)
                    .fillMaxHeight()
                    .pointerInput(categories) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val row = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                down.position.y >= it.offset && down.position.y < it.offset + it.size
                            } ?: return@awaitEachGesture
                            val category = categories.getOrNull(row.index)?.takeIf { it.id == row.key }
                                ?: return@awaitEachGesture
                            val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            } ?: return@awaitEachGesture
                            drag = CategoryDrag(category, row.index, start.position.y, down.position.y - row.offset, row.size)
                            try {
                                updatePreview()
                                val dropped = verticalDrag(start.id) { change ->
                                    val current = drag ?: return@verticalDrag
                                    drag = current.copy(touchY = change.position.y)
                                    change.consume()
                                    updatePreview()
                                }
                                val end = drag
                                if (dropped && end != null && end.index != row.index) {
                                    move(category.id, end.index - row.index)
                                }
                            } finally {
                                drag = null
                                preview = categories
                            }
                        }
                    },
            )
        }
    }
}

private fun LazyListLayoutInfo.crossedCategory(drag: CategoryDrag, preview: List<LibraryCategory>): Int? {
    // Skip stale layout entries until the list has measured the latest preview.
    val rows = visibleItemsInfo
    return rows.lastOrNull {
        it.index > drag.index && drag.center >= it.offset + it.size / 2f && preview.getOrNull(it.index)?.id == it.key
    }?.index ?: rows.firstOrNull {
        it.index < drag.index && drag.center <= it.offset + it.size / 2f && preview.getOrNull(it.index)?.id == it.key
    }?.index
}

@Composable
private fun CategoryOrderRow(
    modifier: Modifier = Modifier,
    system: Boolean,
    handle: Modifier?,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
            if (!system) Box((handle ?: Modifier).size(CategoryHandleWidth, 48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.DragIndicator, contentDescription = null)
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 4.dp))
    }
}
