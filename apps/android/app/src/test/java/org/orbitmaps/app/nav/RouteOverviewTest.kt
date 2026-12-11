package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative

class RouteOverviewTest {
    @Test
    fun countsDownFifteenSecondsThenGoesBack() {
        val o = Overview.open(10_000L)
        assertEquals(15, o.secondsLeft(10_000L))
        assertEquals(15, o.secondsLeft(10_999L))
        assertEquals(14, o.secondsLeft(11_000L))
        assertEquals(1, o.secondsLeft(24_500L))
        assertFalse(o.returnsNow(24_999L))
        assertTrue(o.returnsNow(25_000L))
        assertEquals(0, o.secondsLeft(40_000L))
        assertEquals(1_000L, o.msToNextTick(10_000L))
        assertEquals(250L, o.msToNextTick(12_750L))
        assertEquals("Back to driving (15)", Overview.backLabel(o.secondsLeft(10_000L)))
    }

    @Test
    fun pinnedStaysAndUnpinningCountsAfresh() {
        val pinned = Overview.open(0L).pin(true, 5_000L)
        assertNull(pinned.secondsLeft(60_000L))
        assertFalse(pinned.returnsNow(10 * 60_000L))
        assertEquals("Back to driving", Overview.backLabel(pinned.secondsLeft(60_000L)))
        val again = pinned.pin(false, 70_000L)
        assertEquals(15, again.secondsLeft(70_000L))
        assertFalse(again.returnsNow(84_000L))
        assertTrue(again.returnsNow(85_000L))
    }

    private val line = listOf(LngLat(4.9, 52.0), LngLat(4.9, 52.009), LngLat(4.9, 52.018))
    private val cum = cumulative(line)

    @Test
    fun overviewFitsTheRestOfTheRouteAndTheCar() {
        val car = LngLat(4.901, 52.0095) // a little off the line
        val pts = Overview.points(line, cum, 1_100.0, car)
        assertEquals(car, pts[0])
        // the point on the line where the car is, then the vertices still ahead
        assertEquals(52.0099, pts[1].lat, 1e-4)
        assertEquals(line.last(), pts.last())
        assertEquals(3, pts.size)
        assertTrue(pts.drop(1).none { it.lat < 52.0099 - 1e-4 }) // nothing already driven
    }

    @Test
    fun crowFlyIsTwoPointsAndHidesWhenClose() {
        val car = LngLat(114.05, 22.54)
        val dest = LngLat(114.12, 22.60)
        assertEquals(listOf(car, dest), CrowFly.line(car, dest))
        assertNull(CrowFly.line(car, LngLat(114.0502, 22.54))) // ~20 m: arriving
        assertNull(CrowFly.line(null, dest))
        assertNull(CrowFly.line(car, null))
        // across the antimeridian: drawn the short way
        val l = CrowFly.line(LngLat(179.9, -16.0), LngLat(-179.9, -16.1))!!
        assertEquals(180.1, l[1].lon, 1e-9)
        assertTrue(kotlin.math.abs(l[1].lon - l[0].lon) < 1.0)
    }

    @Test
    fun theStraightLineShowsInThePreviewAndTheOverviewOnly() {
        // Route preview (no trip): shown.
        assertTrue(CrowFly.shows(setting = true, navigating = false, arrived = false, overview = false, previewing = true))
        // Browsing or a free drive (no route): none.
        assertFalse(CrowFly.shows(setting = true, navigating = false, arrived = false, overview = false, previewing = false))
        // A trip, the camera following the car: never over the route.
        assertFalse(CrowFly.shows(setting = true, navigating = true, arrived = false, overview = false, previewing = true))
        // The trip's route overview: shown; after arriving: none.
        assertTrue(CrowFly.shows(setting = true, navigating = true, arrived = false, overview = true, previewing = false))
        assertFalse(CrowFly.shows(setting = true, navigating = true, arrived = true, overview = true, previewing = false))
        // The setting off: never.
        for (nav in listOf(true, false)) for (ov in listOf(true, false)) {
            assertFalse(CrowFly.shows(setting = false, navigating = nav, arrived = false, overview = ov, previewing = true))
        }
    }
}
