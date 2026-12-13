package org.orbitmaps.app.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewPaddingTest {
    private val dp = 1f

    @Test
    fun tallPanelsAreFullyKeptClearNotCappedAtFortyPercent() {
        // 360 x 800 dp phone in the overview: a tall turn card (with "then") and a tall overview sheet.
        val f = HudLayout(dp).frame(360f, 800f, turnHeight = 150f, pillHeight = 0.5f * 800f, speedWidth = 0f, speedHeight = 0f, buttonsWidth = 0f, buttonsHeight = 0f)
        val pad = OverviewPadding.of(f.free, 0f, 0f, 360f, 800f, inset = 24f, dp = dp)
        val top = f.free.y + 24f
        val bottom = 800f - f.free.bottom + 24f
        // The old rule capped the bottom at 320 (40 %): the route went under the sheet.
        assertTrue(bottom > 800f * 0.4f)
        assertEquals(top.toInt(), pad[1])
        assertEquals(bottom.toInt(), pad[3])
        // The window left between the panels is the free area less the inset.
        assertEquals(f.free.h - 48f, 800f - pad[1] - pad[3], 1.5f)
    }

    @Test
    fun aWindowSmallerThanTheMinimumGrowsIntoBothPanelsInProportion() {
        // Free area 40 px tall on an 800 px map: the minimum is max(96, 120) = 120.
        val free = Slot(10f, 300f, 300f, 40f)
        val pad = OverviewPadding.of(free, 0f, 0f, 320f, 800f, inset = 0f, dp = dp)
        val span = 800 - pad[1] - pad[3]
        assertEquals(120f, span.toFloat(), 1.5f)
        // Taken from the top (300) and the bottom (460) in proportion: both cut by the same share.
        assertEquals(300f / 460f, pad[1].toFloat() / pad[3], 0.01f)
    }

    @Test
    fun minimumSpanIsAShareOfTheMapButNeverUnderTheDpFloor() {
        assertEquals(120f, OverviewPadding.minSpan(800f, 1f), 0.01f)
        assertEquals(96f * 2.5f, OverviewPadding.minSpan(1200f, 2.5f), 0.01f)
        assertEquals(50f, OverviewPadding.minSpan(50f, 1f), 0.01f)
    }

    @Test
    fun axisLeavesRoomyPaddingAloneAndNeverGoesNegative() {
        assertEquals(100f to 200f, OverviewPadding.axis(100f, 200f, 800f, 120f))
        assertEquals(0f to 50f, OverviewPadding.axis(-20f, 50f, 800f, 120f))
        val (a, b) = OverviewPadding.axis(500f, 500f, 800f, 120f)
        assertEquals(340f, a, 0.01f)
        assertEquals(340f, b, 0.01f)
    }

    @Test
    fun theHudOriginShiftsThePadding() {
        val free = Slot(12f, 100f, 300f, 400f)
        val pad = OverviewPadding.of(free, 0f, 24f, 324f, 700f, inset = 0f, dp = dp)
        assertArrayEquals(intArrayOf(12, 124, 12, 176), pad)
    }

    @Test
    fun withoutAFrameTheOldBandsAreUsed() {
        assertArrayEquals(intArrayOf(24, 240, 24, 160), OverviewPadding.of(null, 0f, 0f, 400f, 800f, 24f, dp))
    }

    @Test
    fun refitOnlyWhenAnEdgeMovedEnough() {
        val a = Slot(12f, 200f, 300f, 300f)
        assertFalse(OverviewPadding.moved(a, a.copy(y = 205f), dp))
        assertTrue(OverviewPadding.moved(a, a.copy(h = 260f), dp))
        assertTrue(OverviewPadding.moved(null, a, dp))
        assertFalse(OverviewPadding.moved(null, null, dp))
    }
}
