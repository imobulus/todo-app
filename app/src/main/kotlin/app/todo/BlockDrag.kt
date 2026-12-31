package app.todo

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round

/** The place for tasks without a block; real block ids start at 1. */
const val NO_BLOCK = 0L

/** [row] tells apart several tasks of one thread. */
data class Dragged(val id: Long, val isBlock: Boolean, val row: Long = 0)

/** Hold a task and drag it onto a block, or hold a block's name and drag it to another place. Positions are in root coordinates. */
class BlockDrag(private val db: Db, private val onChange: () -> Unit) {
    var order = emptyList<Long>()
    val rows = mutableMapOf<Dragged, Pair<String, Rect>>()
    val blocks = mutableStateMapOf<Long, Rect>()
    var dragged by mutableStateOf<Dragged?>(null)
        private set
    var finger by mutableStateOf(Offset.Zero)

    /** The block under the finger. For a task, everything above the first block means no block. */
    val over: Long? by derivedStateOf {
        val shown = blocks.filterValues { it.height > 0 }
        val under = shown.entries.find { finger.y >= it.value.top && finger.y < it.value.bottom }?.key
        val above = shown.values.all { finger.y < it.top }
        when (dragged?.isBlock) {
            null -> null
            true -> under ?: if (above) order.firstOrNull() else order.lastOrNull()
            false -> under ?: NO_BLOCK.takeIf { above }
        }
    }

    fun start(at: Offset): Boolean {
        finger = at
        dragged = rows.entries.find { at in it.value.second }?.key
        return dragged != null
    }

    fun drop() {
        val item = dragged
        val target = over
        dragged = null
        if (item == null || target == null) return
        if (item.isBlock) db.moveBlock(item.id, target) else db.setBlock(item.id, target.takeIf { it != NO_BLOCK })
        onChange()
    }

    fun cancel() {
        dragged = null
    }
}

@Composable
fun Modifier.dragRow(drag: BlockDrag, item: Dragged?, name: String): Modifier {
    if (item == null) return this
    DisposableEffect(item) { onDispose { drag.rows.remove(item) } }
    return onGloballyPositioned { drag.rows[item] = name to it.boundsInRoot() }.alpha(if (drag.dragged == item) 0.3f else 1f)
}

@Composable
fun Modifier.dropTarget(drag: BlockDrag, blockId: Long): Modifier {
    DisposableEffect(blockId) { onDispose { drag.blocks.remove(blockId) } }
    val dragged = drag.dragged
    val isOver = drag.over == blockId
    if (dragged?.isBlock == true && blockId != NO_BLOCK) {
        // A line on the side where the block will land.
        val line = MaterialTheme.colorScheme.primary
        val below = drag.order.indexOf(dragged.id) < drag.order.indexOf(blockId)
        return onGloballyPositioned { drag.blocks[blockId] = it.boundsInRoot() }.drawWithContent {
            drawContent()
            val y = if (below) size.height else 0f
            if (isOver && dragged.id != blockId) drawLine(line, Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
        }
    }
    val color = if (isOver) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    return (if (blockId == NO_BLOCK) this else onGloballyPositioned { drag.blocks[blockId] = it.boundsInRoot() })
        .background(color, MaterialTheme.shapes.medium)
}

/** Pulling it down and letting go calls [onReload]. */
@Composable
fun DragList(drag: BlockDrag, padding: PaddingValues, onReload: () -> Unit, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var area by remember { mutableStateOf(Rect.Zero) }

    // Dragging near the top or bottom edge scrolls the list.
    LaunchedEffect(drag.dragged) {
        val edge = with(density) { 72.dp.toPx() }
        val top = area.top + with(density) { padding.calculateTopPadding().toPx() }
        while (drag.dragged != null) {
            withFrameNanos {}
            if (drag.finger.y < top + edge / 2) list.scrollBy(-edge / 6) else if (drag.finger.y > area.bottom - edge) list.scrollBy(edge / 6)
        }
    }

    Box(
        // On the box rather than the rows, because a row that scrolls out of view would end its own gesture.
        Modifier.fillMaxSize().onGloballyPositioned { area = it.boundsInRoot() }.pointerInput(drag) {
            detectDragGesturesAfterLongPress(
                onDragStart = { if (drag.start(it + area.topLeft)) haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                onDrag = { change, _ -> drag.finger = change.position + area.topLeft },
                onDragEnd = drag::drop,
                onDragCancel = drag::cancel,
            )
        },
    ) {
        val pull = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = false, onReload, state = pull, // reloading takes no time to show
            indicator = { PullToRefreshDefaults.Indicator(pull, false, Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding())) },
        ) {
            LazyColumn(Modifier.fillMaxSize().imePadding(), list, padding, userScrollEnabled = drag.dragged == null) {
                item { Spacer(Modifier.height(8.dp)) } // sets the first row off from the header
                content()
            }
        }
        drag.dragged?.let { item ->
            val lift = with(density) { Offset(-24.dp.toPx(), -56.dp.toPx()) }
            Surface(
                Modifier.offset { (drag.finger - area.topLeft + lift).round() },
                MaterialTheme.shapes.medium, shadowElevation = 6.dp,
            ) { Text(drag.rows[item]?.first.orEmpty(), Modifier.padding(horizontal = 16.dp, vertical = 10.dp), maxLines = 1) }
        }
    }
}
