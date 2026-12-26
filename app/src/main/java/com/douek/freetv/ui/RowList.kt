package com.douek.freetv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A list of equally tall rows for a remote control. The selection glides to
 * the middle and then the rows move under it.
 *
 * It keeps one more row than fits and hands the one that scrolls out its next
 * content, so a step composes a single row whatever the length of the list.
 * Everything that moves is read while drawing. [identity] tells lists apart.
 */
@Composable
fun RowList(
    count: Int,
    identity: Any,
    visible: Int,
    rowHeight: Dp,
    cursor: () -> Int,
    highlight: () -> Color,
    modifier: Modifier = Modifier,
    row: @Composable (index: Int, lit: () -> Boolean) -> Unit,
) {
    val at = remember(identity) { Animatable(cursor().toFloat()) }
    val latestCursor by rememberUpdatedState(cursor)
    LaunchedEffect(at) {
        snapshotFlow { latestCursor() }.collectLatest { to ->
            if (abs(to - at.value) > visible) at.snapTo(to.toFloat()) else at.animateTo(to.toFloat(), GLIDE)
        }
    }
    val slots = minOf(visible + 1, count)
    // The row at the top edge, with its fraction.
    val top = remember(at, count, visible) {
        { (at.value - (visible - 1) / 2).coerceIn(0f, (count - visible).coerceAtLeast(0).toFloat()) }
    }
    Layout(
        modifier = modifier.clipToBounds().drawBehind {
            if (count == 0) return@drawBehind
            val height = rowHeight.toPx()
            drawRoundRect(
                highlight(), Offset(0f, (at.value - top()) * height + 2.dp.toPx()),
                Size(size.width, height - 4.dp.toPx()), CornerRadius(8.dp.toPx()),
            )
        },
        content = {
            for (slot in 0 until slots) key(slot) { Slot(slot, slots, count, at, top, row) }
        },
    ) { measurables, constraints ->
        val height = rowHeight.roundToPx()
        val rows = measurables.map { it.measure(Constraints.fixed(constraints.maxWidth, height)) }
        layout(constraints.maxWidth, height * visible) {
            rows.forEachIndexed { slot, placeable ->
                placeable.placeWithLayer(0, 0) {
                    translationY = (indexOf(slot, slots, top()) - top()) * height
                }
            }
        }
    }
}

/** The row that a slot shows when [top] is at the top edge. */
internal fun indexOf(slot: Int, slots: Int, top: Float): Int {
    val first = floor(top).toInt()
    return first + Math.floorMod(slot - first, slots)
}

@Composable
private fun Slot(
    slot: Int,
    slots: Int,
    count: Int,
    at: Animatable<Float, *>,
    top: () -> Float,
    row: @Composable (Int, () -> Boolean) -> Unit,
) {
    val index by remember(slot, slots, count, top) { derivedStateOf { indexOf(slot, slots, top()) } }
    Box {
        if (index < count) {
            val mine = index
            val lit = remember(at, mine) { derivedStateOf { at.value.roundToInt() == mine } }
            row(mine) { lit.value }
        }
    }
}

private val GLIDE = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1100f, visibilityThreshold = 0.002f)
