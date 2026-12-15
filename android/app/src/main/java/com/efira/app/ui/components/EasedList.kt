package com.efira.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Rows and height share a spring: animateItem swaps any other spec for a spring when a move is interrupted (fast typing),
 * and the two would part. About 250 ms.
 */
private val RowMove = spring(stiffness = 700f, visibilityThreshold = IntOffset.VisibilityThreshold)

/** Removed rows are gone before the others move far, new ones appear once those are mostly in place: no text over text. */
private val RowGone = tween<Float>(90, easing = LinearEasing)
private val RowCome = tween<Float>(130, delayMillis = 110, easing = LinearEasing)

/** A keyed row of a filtered list: fades in and out, and moves along with [easedListHeight]. */
internal fun LazyItemScope.easedRow(): Modifier = Modifier.animateItem(RowCome, RowMove, RowGone)

/**
 * Eases the list's height as its rows change, but follows its room (the keyboard, a field opening above) at once:
 * animateContentSize restarts on every frame of those and trails behind. Goes right on the LazyColumn of [list].
 *
 * The LazyColumn itself always takes the whole room: it clips to its own height, which would cut off rows on their way
 * up from below the new end.
 */
@Composable
internal fun Modifier.easedListHeight(list: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    val height = remember(list) { EasedHeight(scope) }
    return this.clipToBounds().layout { measurable, constraints ->
        val placeable = measurable.measure(if (constraints.hasBoundedHeight) constraints.copy(minHeight = constraints.maxHeight) else constraints)
        val shown = height.at(rowsEnd(list, placeable.height), constraints.maxHeight).coerceAtLeast(constraints.minHeight)
        layout(placeable.width, shown) { placeable.place(0, 0) }
    }
}

/**
 * Where the rows end: the last one's end, or [measured] when it is out of view. Read unobserved: the list writes its
 * layout info in the same measure pass.
 */
private fun rowsEnd(list: LazyListState, measured: Int): Int {
    val info = Snapshot.withoutReadObservation { list.layoutInfo }
    val last = info.visibleItemsInfo.lastOrNull() ?: return measured
    if (last.index < info.totalItemsCount - 1) return measured
    return (last.offset - info.viewportStartOffset + last.size + info.afterContentPadding).coerceIn(0, measured)
}

/** Called from the measure pass only. */
private class EasedHeight(private val scope: CoroutineScope) {
    private val motion = Animatable(IntOffset.Zero, IntOffset.VectorConverter)

    /** Px still to go: the shown height less [target]. */
    private var left by mutableIntStateOf(0)
    private var target = -1
    private var room = 0

    fun at(rows: Int, room: Int): Int {
        // A list that fills its room before and after changed with the room, not with its rows.
        val filled = rows == room && target == this.room
        if (target >= 0 && rows != target && !filled) moveBy(target - rows)
        target = rows
        this.room = room
        return (rows + left).coerceIn(0, room)
    }

    /**
     * Interrupted, it goes on from its value and velocity, as animateItem does with the rows: a row that stays then holds
     * its place on screen in a panel that grows from the bottom.
     */
    private fun moveBy(delta: Int) {
        val total = left + delta
        left = total
        scope.launch {
            if (!motion.isRunning) motion.snapTo(IntOffset(0, total))
            val end = motion.value.y - total
            motion.animateTo(IntOffset(0, end), RowMove) { left = value.y - end }
        }
    }
}
