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
 * (see [PriorityFit]). With [bottom] the column hugs the bottom edge;
 * children whose priority is in [atBottom] are placed at the bottom of the
 * box instead, under the rest (the box then takes the whole height).
 * [onShown] gets the priorities of the children that fit, after each
 * measurement (e.g. so Back never closes a panel that was left out).
 */
@Composable
fun PriorityStack(
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    bottom: Boolean = false,
    endAligned: Boolean = false,
    atBottom: Set<Int> = emptySet(),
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
        val shownIdx = placeables.indices.filter { it in keep }
        val shown = shownIdx.map { placeables[it] }
        val width = if (endAligned && constraints.hasBoundedWidth) constraints.maxWidth else (shown.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val box = if (constraints.hasBoundedHeight) constraints.maxHeight else null
        val ys = StackPlacement.offsets(shown.map { it.height }, shownIdx.map { prio[it] in atBottom }, gapPx, box, bottom)
        val height = StackPlacement.height(shown.map { it.height }, shownIdx.map { prio[it] in atBottom }, gapPx, box, bottom).coerceIn(constraints.minHeight, maxH)
        layout(width, height) {
            shown.forEachIndexed { k, p -> p.place(if (endAligned) width - p.width else 0, ys[k]) }
        }
    }
}

/**
 * Where [PriorityStack] puts the children it shows (pure, for tests): in
 * order from the top, or, with [bottom], hugging the bottom of the box;
 * children flagged [low] go to the bottom of the box under the others.
 * The children fit the box (PriorityFit), so the groups never overlap.
 */
object StackPlacement {
    private fun sum(h: List<Int>, gap: Int) = h.sum() + gap * (h.size - 1).coerceAtLeast(0)

    fun height(heights: List<Int>, low: List<Boolean>, gap: Int, box: Int?, bottom: Boolean): Int {
        val anchored = box != null && low.any { it }
        if (box != null && (bottom || anchored)) return box
        return sum(heights, gap)
    }

    fun offsets(heights: List<Int>, low: List<Boolean>, gap: Int, box: Int?, bottom: Boolean): List<Int> {
        val anchored = box != null && low.any { it }
        val top = heights.indices.filter { !anchored || !low[it] }
        val under = if (anchored) heights.indices.filter { low[it] } else emptyList()
        val out = IntArray(heights.size)
        var y = if (bottom && box != null && !anchored) box - sum(top.map { heights[it] }, gap) else 0
        for (i in top) {
            out[i] = y
            y += heights[i] + gap
        }
        if (box != null) {
            var ly = box - sum(under.map { heights[it] }, gap)
            for (i in under) {
                out[i] = ly
                ly += heights[i] + gap
            }
        }
        return out.toList()
    }
}
