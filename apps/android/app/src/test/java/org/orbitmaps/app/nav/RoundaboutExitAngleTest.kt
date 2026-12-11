package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs

class RoundaboutExitAngleTest {

    // Driving north up to a roundabout at the equator (0.0003° is about 33 m).
    private val northIn = listOf(LngLat(0.0, 0.0), LngLat(0.0, 0.00015), LngLat(0.0, 0.0003))

    private fun out(fromLng: Double, fromLat: Double, dLng: Double, dLat: Double) =
        listOf(LngLat(fromLng, fromLat), LngLat(fromLng + dLng, fromLat + dLat))

    @Test
    fun anExitToTheEastOfANorthboundEntryIsARightAngleToTheRight() {
        val a = RoundaboutExitAngle.angle(northIn, out(0.0001, 0.0004, 0.0003, 0.0))!!
        assertEquals(90.0, a, 1.0)
    }

    @Test
    fun theRealAngleIsReadNotTheNearestModifier() {
        // Out to the north-east: 45°, where the router would only say "slight right".
        assertEquals(45.0, RoundaboutExitAngle.angle(northIn, out(0.0001, 0.0004, 0.0003, 0.0003))!!, 1.0)
        // Out to the west: a left.
        assertEquals(-90.0, RoundaboutExitAngle.angle(northIn, out(-0.0001, 0.0004, -0.0003, 0.0))!!, 1.0)
        // Back the way the car came.
        assertEquals(180.0, abs(RoundaboutExitAngle.angle(northIn, out(0.0001, 0.0003, 0.0, -0.0003))!!), 1.0)
    }

    @Test
    fun onlyTheLastStretchBeforeTheEntryCounts() {
        // A long road east that bends north for its last 40 m: the car arrives heading north.
        val bent = listOf(LngLat(-0.003, 0.0), LngLat(0.0, 0.0), LngLat(0.0, 0.00036))
        assertEquals(90.0, RoundaboutExitAngle.angle(bent, out(0.0001, 0.0004, 0.0003, 0.0))!!, 1.0)
    }

    @Test
    fun aLineTooShortForAHeadingGivesNoAngle() {
        assertNull(RoundaboutExitAngle.angle(northIn, out(0.0001, 0.0004, 0.00001, 0.0)))
        assertNull(RoundaboutExitAngle.angle(listOf(LngLat(0.0, 0.0)), out(0.0001, 0.0004, 0.0003, 0.0)))
        assertNull(RoundaboutExitAngle.of(null, null))
    }
}
