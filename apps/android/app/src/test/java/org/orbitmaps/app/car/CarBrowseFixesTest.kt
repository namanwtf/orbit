package org.orbitmaps.app.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class CarBrowseFixesTest {
    private val lat0 = 52.37
    private val lon0 = 4.89
    private val perMetreLon = 1.0 / (111_195.0 * Math.cos(Math.toRadians(lat0)))

    private fun at(eastM: Double, speed: Double = 0.0) = CarFix(LngLat(lon0 + eastM * perMetreLon, lat0), null, speed)

    @Test
    fun theFirstFixAlwaysGoesThrough() = assertTrue(CarBrowseFixes.keep(null, at(0.0)))

    @Test
    fun parkedJitterIsDropped() {
        assertFalse(CarBrowseFixes.keep(at(0.0), at(2.0)))
        assertFalse(CarBrowseFixes.keep(at(0.0), at(4.9)))
    }

    @Test
    fun aRealMoveGoesThrough() {
        assertTrue(CarBrowseFixes.keep(at(0.0), at(5.0)))
        assertTrue(CarBrowseFixes.keep(at(0.0, 12.0), at(36.0, 12.0)))
    }

    @Test
    fun stoppingOrStartingGoesThroughEvenWithoutMoving() {
        assertTrue(CarBrowseFixes.keep(at(0.0, 3.0), at(1.0, 0.0)))
        assertTrue(CarBrowseFixes.keep(at(0.0, 0.0), at(1.0, 2.0)))
    }
}
