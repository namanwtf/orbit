package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.ui.RoadAhead

class CameraLimitTest {
    private fun cam(extra: String) = RoadFeature("camera", LngLat(0.0, 51.5), "", extra)

    @Test
    fun milesPerHourAreReadInBothForms() {
        // Packs already published carry the raw OSM value; new ones write unit=mph.
        assertEquals(SpeedLimit(30, "mph"), CameraLimit.parse("maxspeed=30 mph"))
        assertEquals(SpeedLimit(30, "mph"), CameraLimit.parse("maxspeed=30mph"))
        assertEquals(SpeedLimit(30, "mph"), CameraLimit.parse("maxspeed=30;unit=mph"))
        assertEquals(SpeedLimit(30, "mph"), CameraLimit.parse("maxspeed=30 MPH;direction=90"))
    }

    @Test
    fun kilometresPerHour() {
        assertEquals(SpeedLimit(50, "km/h"), CameraLimit.parse("maxspeed=50"))
        assertEquals(SpeedLimit(80, "km/h"), CameraLimit.parse("maxspeed=80;enforcement=average_speed"))
        assertEquals(SpeedLimit(60, "km/h"), CameraLimit.parse("maxspeed=60 km/h"))
    }

    @Test
    fun valuesThatAreNotALimitGiveNone() {
        for (extra in listOf("maxspeed=RU:urban", "maxspeed=none", "maxspeed=signals", "maxspeed=", "maxspeed=0", "maxspeed=20 knots", "", "direction=90")) {
            assertNull(extra, CameraLimit.parse(extra))
        }
    }

    @Test
    fun cameraLimitInKmhConvertsMiles() {
        assertEquals(48, cam("maxspeed=30 mph").cameraLimit)
        assertEquals(48, cam("maxspeed=30;unit=mph").cameraLimit)
        assertEquals(50, cam("maxspeed=50").cameraLimit)
        assertNull(cam("maxspeed=RU:urban").cameraLimit)
        assertNull(cam("maxspeed=none").cameraLimit)
        assertNull(cam("maxspeed=signals").cameraLimit)
    }

    @Test
    fun aThirtyMphCameraIsNotSpeedingAtTwentyFiveMph() {
        val at = RouteFeature(cam("maxspeed=30 mph"), 1_000.0)
        val slow = RoadAhead.camera(at, 600.0, 25 * 0.44704, null)!!
        assertFalse(slow.speeding)
        assertEquals(SpeedLimit(30, "mph"), slow.limit)
        assertTrue(RoadAhead.camera(at, 600.0, 40 * 0.44704, null)!!.speeding)
    }

    @Test
    fun theChipShowsTheSignInTheDisplayUnit() {
        assertEquals("30 mph", RoadAhead.cameraLimitText(SpeedLimit(30, "mph"), "mph"))
        assertEquals("48 km/h", RoadAhead.cameraLimitText(SpeedLimit(30, "mph"), "km/h"))
        assertEquals("50 km/h", RoadAhead.cameraLimitText(SpeedLimit(50, "km/h"), "km/h"))
        assertEquals("31 mph", RoadAhead.cameraLimitText(SpeedLimit(50, "km/h"), "mph"))
    }
}
