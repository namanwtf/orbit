package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drive screen's map buttons (ui/DriveButtonColumn): one column while it fits, then a second one to its left. */
class DriveButtonStackTest {
    @Test
    fun oneColumnTopToBottomWhileItFits() {
        val g = DriveButtonStack.grid(5, 48, 48, 10, 120, 400)
        assertEquals(48, g.width)
        assertEquals(5 * 48 + 4 * 10, g.height)
        assertEquals(DriveButtonStack.Cell(0, 0), g.cells.first())
        assertEquals((0 until 5).map { DriveButtonStack.Cell(0, it * 58) }, g.cells)
    }

    @Test
    fun theFirstButtonStaysAtTheTopOfTheRightColumnWhenWrapped() {
        // Three fit in 200 px: Emergency, overview, search at the right; compass and sound to their left, at the bottom.
        val g = DriveButtonStack.grid(5, 48, 48, 10, 120, 200)
        assertEquals(48 + 10 + 48, g.width)
        assertEquals(3 * 48 + 2 * 10, g.height)
        assertEquals(DriveButtonStack.Cell(58, 0), g.cells[0])
        assertEquals(DriveButtonStack.Cell(58, 58), g.cells[1])
        assertEquals(DriveButtonStack.Cell(58, 116), g.cells[2])
        assertEquals(DriveButtonStack.Cell(0, 58), g.cells[3])
        assertEquals(DriveButtonStack.Cell(0, 116), g.cells[4])
    }

    @Test
    fun noRoomForASecondColumnLeavesTheLastOnesOutAsTheColumnDid() {
        val g = DriveButtonStack.grid(5, 48, 48, 10, 60, 200)
        assertEquals(48, g.width)
        assertTrue(g.cells.take(3).all { it != null })
        assertNull(g.cells[3])
        assertNull(g.cells[4])
    }

    @Test
    fun aBandShorterThanOneButtonStillGivesOneRow() {
        assertEquals(1, DriveButtonStack.rows(48, 10, 20))
        assertEquals(1, DriveButtonStack.columnsRoom(48, 10, 10))
        assertEquals(0, DriveButtonStack.grid(0, 48, 48, 10, 100, 100).width)
    }

    @Test
    fun theButtonSaysWhatItIs() {
        assertEquals("Emergency", DriveButtonStack.EMERGENCY)
        assertTrue(DriveButtonStack.BUTTON_DP >= 48)
    }
}
