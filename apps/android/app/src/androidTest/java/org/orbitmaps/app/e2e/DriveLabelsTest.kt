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
    fun aFrameIsJudgedOnceItsStreetNamesWerePlacedInAnEarlierFrame() {
        val earlier = setOf("Weesperstraat", "Nieuwe Kerkstraat", "Muiderstraat", "Roetersstraat")
        val same = setOf("Weesperstraat", "Muiderstraat", "Nieuwe Kerkstraat", "Sarphatistraat")
        // The earlier read ended at 1 000 ms with 7 frames finished; this one starts at 11 000 ms with 8.
        fun settled(before: Set<String>?, now: Set<String>, startMs: Long = 11_000, frames: Int = 8) =
            DriveLabels.settled(before, 1_000, 7, now, startMs, frames)
        // The first read has nothing to compare with.
        assertFalse(settled(null, earlier))
        // Seen on CI right after a turn: the new view's first frame has no street name placed.
        assertFalse(settled(earlier, emptySet()))
        // Only two of its names were placed before: most are new, still fading in.
        assertFalse(settled(earlier, setOf("Weesperstraat", "Muiderstraat", "Sarphatistraat", "Plantage Middenlaan")))
        assertTrue(settled(earlier, same))
        // No frame finished since the earlier read: it is the same frame read again.
        assertFalse(settled(earlier, same, frames = 7))
        // Closer than MapLibre's fade (a fast phone): the earlier read's names may still be fading in.
        assertFalse(settled(earlier, same, startMs = 1_000 + DriveLabels.FADE_MS - 1))
        assertTrue(settled(earlier, same, startMs = 1_000 + DriveLabels.FADE_MS))
    }

    @Test
    fun onlyTheLightDayMapCounts() {
        // Seen on CI: the night map still on screen is grey all over, inside names too.
        assertFalse(DriveLabelInk(10_000, 961, 228, 62, 0.19).dayMap)
        assertTrue(DriveLabelInk(10_000, 40, 10, 2, 0.85).dayMap)
    }
}
