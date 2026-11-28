package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/** The wrong-turn planning of the reroute scenario, on synthetic routes. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class OffRouteTest {
    private val start = LngLat(4.90096, 52.37743)

    /** A straight route north, [m] metres long. */
    private fun north(m: Double) = listOf(start, OffRoute.offset(start, 0.0, m))

    @Test
    fun offsetMovesTheRightDistanceAndWay() {
        val east = OffRoute.offset(start, 90.0, 500.0)
        assertEquals(500.0, haversine(start, east), 2.0)
        assertTrue(east.lon > start.lon)
        assertEquals(start.lat, east.lat, 1e-9)
    }

    @Test
    fun alongEmitsOneFixPerSecond() {
        val fixes = OffRoute.along(north(1_000.0), 0.0, 120.0, 12.0)
        assertEquals(11, fixes.size)
        assertEquals(0.0, fixes.first().bearing!!, 0.5)
        assertEquals(120.0, haversine(start, fixes.last().position), 2.0)
    }

    @Test
    fun wrongTurnLeavesAStraightRoute() {
        val plan = OffRoute.plan(north(3_000.0))
        assertNotNull(plan)
        plan!!
        assertEquals(250.0, plan.departAtM, 0.1)
        assertEquals(90.0, plan.turnDeg, 0.1) // right first
        assertTrue(plan.minOffsetM >= OffRoute.MIN_OFFSET_M)
        val end = plan.away.last().position
        assertTrue(OffRoute.distanceTo(north(3_000.0), end) > 250)
        assertTrue(end.lon > start.lon) // right of a northbound route is east
    }

    @Test
    fun turnsLeftWhenTheRouteComesBackOnTheRight() {
        // North 400 m, 100 m east, then south: a right turn at 250 m runs into the southbound leg.
        val a = OffRoute.offset(start, 0.0, 400.0)
        val b = OffRoute.offset(a, 90.0, 100.0)
        val route = listOf(start, a, b, OffRoute.offset(b, 180.0, 2_000.0))
        val plan = OffRoute.plan(route)!!
        assertEquals(250.0, plan.departAtM, 0.1)
        assertEquals(-90.0, plan.turnDeg, 0.1)
        assertTrue(plan.minOffsetM >= OffRoute.MIN_OFFSET_M)
    }

    @Test
    fun tooShortRouteHasNoPlan() {
        assertNull(OffRoute.plan(north(400.0)))
        assertNull(OffRoute.plan(listOf(start)))
    }
}
