package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RotationHeadingTest {
    // Rotation matrices map device axes to (east, north, up), row-major like SensorManager's.

    @Test
    fun flatInPortraitTheTopEdgeIsTheHeading() {
        // Flat, top edge pointing north.
        val north = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertEquals(0.0, RotationHeadingSensor.headingFromRotation(north, landscape = false)!!, 1e-6)
        // Flat, top edge pointing east: device y = east, device x = south.
        val east = floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)
        assertEquals(90.0, RotationHeadingSensor.headingFromRotation(east, landscape = false)!!, 1e-6)
    }

    @Test
    fun uprightInAMountTheBackOfThePhoneIsTheHeading() {
        // Upright facing the driver, back to the north: x = east, y = up, z (screen) = south.
        val north = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
        assertEquals(0.0, RotationHeadingSensor.headingFromRotation(north, landscape = false)!!, 1e-6)
        // Back to the west: x = north, y = up, z (screen) = east.
        val west = floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f)
        assertEquals(270.0, RotationHeadingSensor.headingFromRotation(west, landscape = true)!!, 1e-6)
    }

    @Test
    fun flatInLandscapeGivesNoReading() {
        val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertNull(RotationHeadingSensor.headingFromRotation(flat, landscape = true))
    }
}
