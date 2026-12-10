package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Which layers count as the map's names in the drive's labels check (DriveLabels), and its share. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class DriveLabelsTest {
    @Test
    fun theAppsLayersAreNotTheMapsNames() {
        assertTrue(DriveLabelInk.appLayer("orbit-route-chevrons"))
        assertTrue(DriveLabelInk.appLayer("orbit-puck"))
        // A pack's layers carry their source as a prefix.
        assertTrue(DriveLabelInk.appLayer("pack/orbit-route-raised-chevrons"))
        assertFalse(DriveLabelInk.appLayer("road-label"))
        assertFalse(DriveLabelInk.appLayer("amsterdam/poi-z15"))
        assertFalse(DriveLabelInk.appLayer("place-major"))
    }

    @Test
    fun shareIsInkInsideNamesOverTheOpenMap() {
        assertEquals(0.0, DriveLabelInk(0, 0, 0, 0, 0.0).share, 1e-12)
        assertEquals(0.001, DriveLabelInk(10_000, 40, 10, 2, 0.85).share, 1e-12)
        // Grey outside the names (the route's casing, a bridge shadow) does not count.
        assertEquals(0.0, DriveLabelInk(10_000, 500, 0, 0, 0.85).share, 1e-12)
    }

    @Test
    fun aDarkPanelAndItsNeighboursAreLeftOutLettersAreNot() {
        // 5 × 3 cells of 100 samples: a panel cell (90 of ink) at (1, 1), a name's letters (30) at (4, 1).
        val gw = 5
        val gh = 3
        val open = IntArray(gw * gh) { 100 }
        val ink = IntArray(gw * gh)
        ink[1 * gw + 1] = 90
        ink[1 * gw + 4] = 30
        val panel = DriveLabelInk.panelCells(open, ink, gw, gh)
        for (y in 0 until gh) for (x in 0 until gw) assertEquals("cell $x,$y", x <= 2, panel[y * gw + x])
        // Too few samples read (a cell cut by a view's mask) is not a panel.
        val few = IntArray(gw * gh) { 4 }
        assertFalse(DriveLabelInk.panelCells(few, IntArray(gw * gh) { 4 }, gw, gh).any { it })
    }

    @Test
    fun theStylesBackgroundTellsDayFromNight() {
        // Orbit day #f4f2ec and Orbit night #121826 (assets/styles), as the drive's style check reads them.
        assertTrue(StyleTheme.luminance(0xFFF4F2EC.toInt()) >= 0.6)
        assertTrue(StyleTheme.luminance(0xFF121826.toInt()) <= 0.3)
    }

    @Test
    fun onlyTheLightDayMapCounts() {
        // Seen on CI: the night map still on screen is grey all over, inside names too.
        assertFalse(DriveLabelInk(10_000, 961, 228, 62, 0.19).dayMap)
        assertTrue(DriveLabelInk(10_000, 40, 10, 2, 0.85).dayMap)
    }
}
