package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Priority of a child of [PriorityStack]: lower is more important. */
fun Modifier.priority(p: Int): Modifier = layoutId(p)

/**
 * Bottom edge of the children that are not pinned to the bottom (0 when there are none), as an
 * alignment line of [PriorityStack]: the parent reads it to put something right under them.
 */
val StackContentBottom = HorizontalAlignmentLine { a, b -> maxOf(a, b) }

/** Top edge of the children pinned to the bottom ([PriorityStack] `atBottom`); unspecified when there are none. */
val StackLowTop = HorizontalAlignmentLine { a, b -> minOf(a, b) }

/**
 * A column that never overflows its box: when the children do not all fit,
 * the least important ones ([priority]) are left out until there is room
 * (see [PriorityFit]). With [bottom] the column hugs the bottom edge;
 * children whose priority is in [atBottom] are placed at the bottom of the
 * box instead, under the rest (the box then takes the whole height).
 * [fitReserve] is room (px) the parent keeps for something else inside the
 * box (e.g. the speed circle between the top children and the bottom ones):
 * the children are chosen to fit the box minus that, but still placed in the
 * whole box. The bottom edge of the top children and the top of the bottom
 * ones are given as [StackContentBottom] and [StackLowTop].
 * [onShown] gets the priorities of the children that fit, after each
 * measurement (e.g. so Back never closes a panel that was left out).
 * Children whose priority is in [fill] (a panel the user opened) are not
 * left out for being tall: they are measured in the room the more
 * important ones leave and take what they need of it ([PriorityFit.plan]).
 */
@Composable
fun PriorityStack(
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    bottom: Boolean = false,
    endAligned: Boolean = false,
    atBottom: Set<Int> = emptySet(),
    onShown: ((Set<Int>) -> Unit)? = null,
    fitReserve: () -> Int = { 0 },
    fill: Set<Int> = emptySet(),
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val prio = measurables.map { (it.layoutId as? Int) ?: Int.MAX_VALUE }
        // Each child is measured once: the fixed ones now, a [fill] one in the room the plan gives it.
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        measurables.forEachIndexed { i, m -> if (prio[i] !in fill) placeables[i] = m.measure(loose) }
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE / 2
        val keep = PriorityFit.plan(
            placeables.map { it?.height }, prio, maxH, fitReserve(), gapPx, PriorityFit.MIN_FILL_DP.dp.roundToPx(),
        ) { i, room -> measurables[i].measure(loose.copy(maxHeight = if (constraints.hasBoundedHeight) room else Constraints.Infinity)).also { placeables[i] = it }.height }.keys
        onShown?.invoke(keep.map { prio[it] }.toSet())
        val shownIdx = placeables.indices.filter { it in keep }
        val shown = shownIdx.map { placeables[it]!! }
        val width = if (endAligned && constraints.hasBoundedWidth) constraints.maxWidth else (shown.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val box = if (constraints.hasBoundedHeight) constraints.maxHeight else null
        val ys = StackPlacement.offsets(shown.map { it.height }, shownIdx.map { prio[it] in atBottom }, gapPx, box, bottom)
        val height = StackPlacement.height(shown.map { it.height }, shownIdx.map { prio[it] in atBottom }, gapPx, box, bottom).coerceIn(constraints.minHeight, maxH)
        val lowFlags = shownIdx.map { prio[it] in atBottom }
        val anchored = box != null && lowFlags.any { it }
        val topBottom = shown.indices.filter { !anchored || !lowFlags[it] }.maxOfOrNull { ys[it] + shown[it].height } ?: 0
        val lines = buildMap<androidx.compose.ui.layout.AlignmentLine, Int> {
            put(StackContentBottom, topBottom)
            if (anchored) put(StackLowTop, shown.indices.filter { lowFlags[it] }.minOf { ys[it] })
        }
        layout(width, height, lines) {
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
