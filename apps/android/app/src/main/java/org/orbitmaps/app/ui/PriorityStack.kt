package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Priority of a child of [PriorityStack]: lower is more important. */
fun Modifier.priority(p: Int): Modifier = layoutId(p)

/**
 * A column that never overflows its box: when the children do not all fit,
 * the least important ones ([priority]) are left out until there is room
 * (see [PriorityFit]). With [bottom] the column hugs the bottom edge.
 * [onShown] gets the priorities of the children that fit, after each
 * measurement (e.g. so Back never closes a panel that was left out).
 */
@Composable
fun PriorityStack(
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    bottom: Boolean = false,
    endAligned: Boolean = false,
    onShown: ((Set<Int>) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val prio = measurables.map { (it.layoutId as? Int) ?: Int.MAX_VALUE }
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE / 2
        val keep = PriorityFit.pick(placeables.map { it.height }, prio, maxH, gapPx)
        onShown?.invoke(keep.map { prio[it] }.toSet())
        val shown = placeables.filterIndexed { i, _ -> i in keep }
        val width = if (endAligned && constraints.hasBoundedWidth) constraints.maxWidth else (shown.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val used = shown.sumOf { it.height } + gapPx * (shown.size - 1).coerceAtLeast(0)
        val height = if (bottom && constraints.hasBoundedHeight) constraints.maxHeight else used.coerceIn(constraints.minHeight, maxH)
        layout(width, height) {
            var y = if (bottom) height - used else 0
            for (p in shown) {
                p.place(if (endAligned) width - p.width else 0, y)
                y += p.height + gapPx
            }
        }
    }
}
