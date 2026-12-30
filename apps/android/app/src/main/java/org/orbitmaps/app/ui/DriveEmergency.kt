package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The drive screen's Emergency button, at the top of the round map buttons: the danger red with
 * a white beacon ([Glyph.EMERGENCY]) and a thin white ring, the size of the other map buttons. A
 * tap opens the emergency card over the drive (call, the position to send, the nearest help); the
 * trip goes on underneath. Static: no animation, nothing drawn per frame.
 */
@Composable
fun EmergencyHudButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Box(
        modifier
            .size(DriveButtonStack.BUTTON_DP.dp)
            .clip(CircleShape)
            .background(c.dangerFill)
            .border(1.5.dp, Color.White, CircleShape)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics { contentDescription = DriveButtonStack.EMERGENCY },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(Glyph.EMERGENCY, Color.White, 24.dp) }
}

/**
 * The drive screen's round map buttons, top to bottom in the order given, against the right
 * edge. When the room the HUD gives them ([HudLayout.buttonsRoom]: the free band's height, and
 * the width beside the car's ring) is too short for one column, the rest go into a column to the
 * left, at the bottom, so every button stays whole and tappable; only when that room has no width
 * for another column do the last ones wait, as the one column did before.
 */
@Composable
fun DriveButtonColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = DriveButtonStack.GAP_DP.dp.roundToPx()
        val loose = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val placeables = measurables.map { it.measure(loose) }
        val cellW = placeables.maxOfOrNull { it.width } ?: 0
        val cellH = placeables.maxOfOrNull { it.height } ?: 0
        val grid = DriveButtonStack.grid(placeables.size, cellW, cellH, gap, constraints.maxWidth, constraints.maxHeight)
        layout(grid.width.coerceIn(constraints.minWidth, constraints.maxWidth), grid.height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            placeables.forEachIndexed { i, p ->
                val cell = grid.cells.getOrNull(i) ?: return@forEachIndexed
                // Right-aligned in its cell, as the one column was (horizontalAlignment = End).
                p.place(cell.x + (cellW - p.width), cell.y + (cellH - p.height))
            }
        }
    }
}

/** The arithmetic of [DriveButtonColumn], kept apart from Compose so it is unit-tested. */
object DriveButtonStack {
    const val BUTTON_DP = 48
    const val GAP_DP = 10
    const val EMERGENCY = "Emergency"

    /** A button's top-left corner in the stack (px). */
    data class Cell(val x: Int, val y: Int)

    /** The stack's size and each button's place, in order; a null cell is a button with no room. */
    data class Grid(val width: Int, val height: Int, val cells: List<Cell?>)

    /** How many buttons one column of [maxHeight] holds (at least one). */
    fun rows(cellH: Int, gap: Int, maxHeight: Int): Int =
        if (cellH <= 0) 1 else ((maxHeight + gap) / (cellH + gap)).coerceAtLeast(1)

    /** How many columns [maxWidth] holds (at least one). */
    fun columnsRoom(cellW: Int, gap: Int, maxWidth: Int): Int =
        if (cellW <= 0) 1 else ((maxWidth + gap) / (cellW + gap)).coerceAtLeast(1)

    /**
     * [count] buttons of [cellW] by [cellH]: the first column (at the right edge) top to bottom,
     * then a column to its left, at the bottom, and so on while [maxWidth] has room.
     */
    fun grid(count: Int, cellW: Int, cellH: Int, gap: Int, maxWidth: Int, maxHeight: Int): Grid {
        if (count <= 0) return Grid(0, 0, emptyList())
        val rows = rows(cellH, gap, maxHeight).coerceAtMost(count)
        val needed = (count + rows - 1) / rows
        val columns = needed.coerceAtMost(columnsRoom(cellW, gap, maxWidth))
        val width = columns * cellW + (columns - 1) * gap
        val height = rows * cellH + (rows - 1) * gap
        val cells = (0 until count).map { i ->
            val col = i / rows
            if (col >= columns) return@map null
            val inCol = minOf(rows, count - col * rows)
            // A shorter column (the rest) sits at the bottom, next to the last buttons of the one before.
            val row = (i % rows) + (rows - inCol)
            Cell(width - (col + 1) * cellW - col * gap, row * (cellH + gap))
        }
        return Grid(width, height, cells)
    }
}
