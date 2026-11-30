package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The compass reset's pure toggle (ui/NavHud CompassReset). */
class CompassResetTest {
    @Test
    fun northUpDetection() {
        assertTrue(CompassReset.isNorthUp(0.0))
        assertTrue(CompassReset.isNorthUp(1.0))
        assertTrue(CompassReset.isNorthUp(359.0))
        assertFalse(CompassReset.isNorthUp(45.0))
        assertFalse(CompassReset.isNorthUp(180.0))
    }

    @Test
    fun followingHeadingUpTapSwingsNorthUp() {
        // Map is heading-up (bearing 90 = the course). A tap turns on north-up and eases to 0.
        val a = CompassReset.onTap(currentBearingDeg = 90.0, courseDeg = 90.0, following = true, northUpMode = false)
        assertTrue(a.northUpMode)
        assertEquals(0.0, a.easeToBearingDeg!!, 1e-6)
    }

    @Test
    fun followingNorthUpTapSwingsBackToHeading() {
        // Map is north-up (bearing 0) and holding north-up. A tap goes back to heading-up (the course).
        val a = CompassReset.onTap(currentBearingDeg = 0.0, courseDeg = 90.0, following = true, northUpMode = true)
        assertFalse(a.northUpMode)
        assertEquals(90.0, a.easeToBearingDeg!!, 1e-6)
    }

    @Test
    fun followingTapIsStillAToggleWhenAlreadyThere() {
        // Turning on north-up while the map already happens to sit north: mode flips, no redundant move.
        val a = CompassReset.onTap(currentBearingDeg = 0.5, courseDeg = 90.0, following = true, northUpMode = false)
        assertTrue(a.northUpMode)
        assertNull(a.easeToBearingDeg)
        // Turning off while already heading-up: mode flips back, no move.
        val b = CompassReset.onTap(currentBearingDeg = 91.0, courseDeg = 90.0, following = true, northUpMode = true)
        assertFalse(b.northUpMode)
        assertNull(b.easeToBearingDeg)
    }

    @Test
    fun browsingTapOnlyPointsNorth() {
        // Not following: a rotated map is pointed north; the north-up follow flag is never set.
        val a = CompassReset.onTap(currentBearingDeg = 120.0, courseDeg = 0.0, following = false, northUpMode = false)
        assertFalse(a.northUpMode)
        assertEquals(0.0, a.easeToBearingDeg!!, 1e-6)
        // Already north: nothing to do.
        val b = CompassReset.onTap(currentBearingDeg = 0.0, courseDeg = 0.0, following = false, northUpMode = false)
        assertFalse(b.northUpMode)
        assertNull(b.easeToBearingDeg)
    }
}
