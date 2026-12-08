package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.map.RouteLevels
import org.orbitmaps.app.map.RouteTrail
import org.orbitmaps.app.map.TrailPlan

/**
 * After a reroute the map's driven part, see-through start, speed colours and link start
 * again on the new route (per route), while the trip rail keeps the trip's progress (per
 * trip, TripProgress): the pure pieces the drive screen draws from (ui/MainScreen keys them
 * on the route).
 */
class RerouteMapTrimTest {
    private val origin = LngLat(4.90096, 52.37743)

    /** [n] points [stepM] apart heading east ([north] = 0) or north from [from]. */
    private fun line(from: LngLat, n: Int, stepM: Double, north: Boolean = false): List<LngLat> =
        (0 until n).map { i ->
            val m = i * stepM
            if (north) LngLat(from.lon, from.lat + m / 110_540.0) else LngLat(from.lon + m / (111_320.0 * Math.cos(Math.toRadians(from.lat))), from.lat)
        }

    @Test
    fun theNewRouteStartsWithNothingDrivenWhileTheRailKeepsTheTrip() {
        // The old route: 2 km east, 600 m of it driven when the car turns off.
        val old = line(origin, 21, 100.0)
        val oldCum = cumulative(old)
        val oldLength = oldCum.last()
        val oldLeft = oldLength - 600.0
        val oldPlan = TrailPlan(RouteTrail.of(oldCum, RouteLevels.unknown(oldLength)) { 0 })
        oldPlan.update(TripProgress.driven(oldLength, oldLeft), 0)
        assertTrue(oldPlan.done > 0)

        // The new route from where the car is, 1.5 km north. Its first fix: all of it left.
        val new = line(old[6], 16, 100.0, north = true)
        val newCum = cumulative(new)
        val newLength = newCum.last()
        val drivenOnNew = TripProgress.driven(newLength, newLength)
        assertEquals(0.0, drivenOnNew, 0.0)
        // The map: a new plan per route (MapController.setTrail), nothing grey on the new route.
        val newTrail = RouteTrail.of(newCum, RouteLevels.unknown(newLength)) { 0 }
        val plan = TrailPlan(newTrail)
        assertEquals(0, plan.done)
        plan.update(drivenOnNew, 0)
        assertEquals(0, plan.done)
        assertEquals(0.0, plan.greyEnd, 0.0)

        // The rail: the 600 m driven on the old route stay.
        val before = TripProgress.carried(0.0, oldLength, oldLeft)
        assertEquals(600.0, before, 1e-6)
        val fraction = TripProgress.fraction(before, newLength, newLength)
        assertEquals((600.0 / (600.0 + newLength)).toFloat(), fraction, 1e-4f)

        // The driven part follows the car on the new route only: three points along it, grey to there.
        plan.update(newCum[3], 1_000)
        assertEquals(newCum[3], plan.greyEnd, 1e-9)
        assertEquals(newTrail.cellAt(newCum[3]), plan.done)
    }

    @Test
    fun theSpeedColoursAreTheNewRoutesOwn() {
        // The old route fast all the way, the new one slow then fast: the stops differ, so the map sets them again.
        val oldStops = RouteLevels.colorStops(listOf(SpeedRun(0.0, 2000.0, 80.0)), 2000.0)
        val newStops = RouteLevels.colorStops(listOf(SpeedRun(0.0, 500.0, 20.0), SpeedRun(500.0, 1500.0, 80.0)), 1500.0)
        assertNotEquals(oldStops, newStops)
        assertEquals(SpeedRun.CRAWL, newStops.first().argb)
        assertEquals(0.0, newStops.first().t, 0.0)
    }

    @Test
    fun theLinkToTheRouteStartsAgainOnTheNewRoute() {
        val link = RouteLink()
        val oldRoute = Any()
        val newRoute = Any()
        val car = line(origin, 2, 40.0, north = true)[1]
        // On the old route's line: joined, no link for the rest of it.
        assertNull(link.update(oldRoute, car, onLine = true) { origin })
        assertNull(link.update(oldRoute, car, onLine = false) { origin })
        // A new route starting 40 m from the car, which is apart from it: linked again.
        assertNotNull(link.update(newRoute, car, onLine = false) { origin })
    }
}
