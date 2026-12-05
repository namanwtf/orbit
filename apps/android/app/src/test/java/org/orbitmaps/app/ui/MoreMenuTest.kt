package org.orbitmaps.app.ui

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MoreMenuTest {
    private val window = IntSize(360, 800)
    private val popup = IntSize(200, 250)

    @Test
    fun opensBesideTheButtonWithBottomsLinedUp() {
        val button = IntRect(300, 500, 348, 548)
        assertEquals(IntOffset(90, 298), MoreMenuPlacement.position(button, window, popup, gap = 10, rtl = false))
    }

    @Test
    fun rightToLeftOpensOnTheOtherSideAndStaysInTheWindow() {
        val button = IntRect(12, 500, 60, 548)
        assertEquals(IntOffset(70, 298), MoreMenuPlacement.position(button, window, popup, gap = 10, rtl = true))
        val farRight = IntRect(300, 500, 348, 548)
        assertEquals(160, MoreMenuPlacement.position(farRight, window, popup, gap = 10, rtl = true).x)
    }

    @Test
    fun aButtonNearTheTopKeepsTheMenuOnScreen() {
        val button = IntRect(300, 40, 348, 88)
        assertEquals(0, MoreMenuPlacement.position(button, window, popup, gap = 10, rtl = false).y)
        val tiny = IntSize(150, 120)
        assertEquals(0, MoreMenuPlacement.position(IntRect(300, 40, 348, 88), tiny, popup, gap = 10, rtl = false).x)
    }
}
