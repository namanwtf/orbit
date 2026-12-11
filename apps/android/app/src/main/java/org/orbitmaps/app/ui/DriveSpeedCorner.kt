package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * How many of the hazard notes fit above the speed pill, kept apart from
 * Compose so it is unit-tested: the nearest first, each with a [gap] above
 * the pill or the note below it, as many as fit in [room] after the pill.
 * The old alert column left out what did not fit in the same way.
 */
object NoteStack {
    fun fit(pillHeight: Int, noteHeights: List<Int>, room: Int, gap: Int): Int {
        var used = pillHeight
        var n = 0
        for (h in noteHeights) {
            if (used + gap + h > room) break
            used += gap + h
            n++
        }
        return n
    }
}

/**
 * The speed corner, bottom-left above the trip bar: the speed [pill], and
 * above it every hazard note ahead ([notes], nearest first, the nearest right
 * above the pill). When the room runs out the furthest notes wait for room,
 * never the pill.
 */
@Composable
fun NotesAbovePill(notes: List<DriveNotes.Note>, modifier: Modifier = Modifier, pill: @Composable () -> Unit) {
    Layout(
        content = {
            pill()
            for (n in notes) DriveNoteView(n)
        },
        modifier = modifier,
    ) { m, c ->
        val gap = 6.dp.roundToPx()
        val loose = Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight)
        val pillP = m.firstOrNull()?.measure(loose)
        val pillH = pillP?.height ?: 0
        val noteP = m.drop(1).map { it.measure(loose) }
        val shown = NoteStack.fit(pillH, noteP.map { it.height }, c.maxHeight, gap)
        val placed = noteP.take(shown)
        val w = (listOfNotNull(pillP) + placed).maxOfOrNull { it.width } ?: 0
        val h = pillH + placed.sumOf { it.height + gap }
        layout(w.coerceIn(c.minWidth, c.maxWidth), h.coerceIn(c.minHeight, c.maxHeight)) {
            var y = h - pillH
            pillP?.place(0, y)
            for (p in placed) {
                y -= gap + p.height
                p.place(0, y)
            }
        }
    }
}
