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
    fun onlyTheLightDayMapCounts() {
        // Seen on CI: the night map still on screen is grey all over, inside names too.
        assertFalse(DriveLabelInk(10_000, 961, 228, 62, 0.19).dayMap)
        assertTrue(DriveLabelInk(10_000, 40, 10, 2, 0.85).dayMap)
    }
}
