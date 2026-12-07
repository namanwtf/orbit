package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Scenarios.AMSTERDAM
import org.orbitmaps.app.location.fusion.Scenarios.DELHI
import org.orbitmaps.app.location.fusion.Scenarios.fix
import org.orbitmaps.app.location.fusion.Scenarios.offset
import org.orbitmaps.app.location.fusion.Scenarios.towards
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

class RouteSnapperTest {
    private val road = Scenarios.straight()

    @Test
    fun aGoodFixIsDrawnOnTheRoute() {
        val s = RouteSnapper()
        val p = offset(towards(AMSTERDAM, 0.0, 500.0), 8.0, 0.0)
        val snap = s.snap(road, fix(p, 0, acc = 5.0, speed = 10.0, course = 0.0))!!
        assertEquals(500.0, snap.along, 1.0)
        assertEquals(8.0, snap.offsetM, 0.5)
        assertTrue(haversine(snap.point, towards(AMSTERDAM, 0.0, 500.0)) < 1.0)
        assertEquals(0.0, snap.bearing, 0.5)
    }

    @Test
    fun theLateralToleranceGrowsWithAccuracy() {
        assertEquals(25.0, RouteSnapper.toleranceM(5.0), 1e-9)
        assertEquals(50.0, RouteSnapper.toleranceM(20.0), 1e-9)
        assertEquals(80.0, RouteSnapper.toleranceM(200.0), 1e-9)
        val p = offset(towards(AMSTERDAM, 0.0, 500.0), 40.0, 0.0)
        // 40 m off with a 5 m fix: a parallel street, shown where it is.
        assertNull(RouteSnapper().snap(road, fix(p, 0, acc = 5.0, speed = 10.0)))
        // 40 m off with a 20 m fix: within its error, drawn on the route.
        assertNotNull(RouteSnapper().snap(road, fix(p, 0, acc = 20.0, speed = 10.0)))
    }

    @Test
    fun offRouteIsNeverSnapped() {
        val s = RouteSnapper()
        val p = towards(AMSTERDAM, 0.0, 500.0)
        assertNull(s.snap(road, fix(p, 0, speed = 10.0), offRoute = true))
        assertNull(s.lastAlong)
    }

    @Test
    fun ferrostarsSnappedPointIsTheMeasurement() {
        val s = RouteSnapper()
        val raw = offset(towards(AMSTERDAM, 0.0, 500.0), 6.0, 3.0)
        val ferrostar = towards(AMSTERDAM, 0.0, 497.0)
        val snap = s.snap(road, fix(raw, 0, acc = 5.0, speed = 10.0), measured = ferrostar)!!
        assertEquals(497.0, snap.along, 0.5)
    }

    @Test
    fun jitterDoesNotSlideTheCarBackwards() {
        val s = RouteSnapper()
        s.snap(road, fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 1.2, course = 0.0))
        val back = s.snap(road, fix(towards(AMSTERDAM, 0.0, 496.0), 1000, acc = 5.0, speed = 1.2, course = 0.0))!!
        assertEquals(500.0, back.along, 0.5)
    }

    @Test
    fun aUTurnGoesBackAlongTheRoute() {
        val s = RouteSnapper()
        s.snap(road, fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 5.0, course = 0.0))
        val back = s.snap(road, fix(towards(AMSTERDAM, 0.0, 492.0), 1000, acc = 5.0, speed = 5.0, course = 180.0))!!
        assertEquals(492.0, back.along, 0.5)
    }

    /** North 500 m on x = 0, a U-turn through a median gap, back south on x = 18 (a dual carriageway). */
    private fun medianGapUTurn(): RouteLine {
        val out = (0..10).map { offset(DELHI, 0.0, it * 50.0) }
        val back = (10 downTo 0).map { offset(DELHI, 18.0, it * 50.0) }
        val pts = out + back
        val cum = org.orbitmaps.app.geo.cumulative(pts)
        return RouteLine(pts, cum, doubleArrayOf(cum[10], cum[11], cum.last()))
    }

    @Test
    fun aFixPulledOntoTheWayBackOfAUTurnDoesNotThrowTheCarThere() {
        val route = medianGapUTurn()
        for (course in listOf(0.0, null)) {
            val s = RouteSnapper()
            s.snap(route, fix(offset(DELHI, 0.0, 400.0), 0, acc = 10.0, speed = 10.0, course = course))
            // 90 m before the gap the fix drifts 15 m across, nearer the way back than the way out.
            val drifted = offset(DELHI, 15.0, 410.0)
            val snap = s.snap(route, fix(drifted, 1000, acc = 10.0, speed = 10.0, course = course), measured = offset(DELHI, 0.0, 410.0))!!
            assertEquals("course $course: still on the way out", 410.0, snap.along, 2.0)
        }
        // Having turned at an earlier gap and driving south on the way back, the car is shown there.
        val s = RouteSnapper()
        s.snap(route, fix(offset(DELHI, 0.0, 400.0), 0, acc = 10.0, speed = 10.0, course = 0.0))
        val turned = s.snap(route, fix(offset(DELHI, 18.0, 390.0), 2000, acc = 10.0, speed = 10.0, course = 180.0))!!
        assertEquals(route.length - 390.0, turned.along, 2.0)
    }

    @Test
    fun aRoadDrivenTwiceSnapsToThePassBeingDriven() {
        val route = Scenarios.outAndBack(DELHI, 500.0)
        val s = RouteSnapper()
        // On the way back, 200 m from the start: the same point as 200 m on the way out.
        val p = towards(DELHI, 0.0, 200.0)
        val first = s.snap(route, fix(p, 0, acc = 5.0, speed = 10.0, course = 180.0), hint = 790.0)!!
        assertEquals(800.0, first.along, 1.0)
        val next = s.snap(route, fix(towards(DELHI, 0.0, 190.0), 1000, acc = 5.0, speed = 10.0, course = 180.0))!!
        assertEquals(810.0, next.along, 1.0)
    }

    @Test
    fun lowAccuracyUrbanFixesAreBlendedNotFollowed() {
        val rnd = Random(3)
        val s = RouteSnapper()
        val v = 8.0
        var rawErr = 0.0
        var shownErr = 0.0
        var lastAlong = 0.0
        var n = 0
        for (i in 0..120) {
            val truth = 200 + i * v
            // Urban canyon from fix 20 on: 40–70 m accuracy, multipath pulls along and across the road.
            val urban = i >= 20
            val acc = if (urban) 40.0 + rnd.nextDouble() * 30 else 5.0
            val alongNoise = if (urban) rnd.nextGaussian() * 35 else 0.0
            val crossNoise = if (urban) rnd.nextGaussian() * 15 else 0.0
            val p = offset(towards(AMSTERDAM, 0.0, truth + alongNoise), crossNoise, 0.0)
            val snap = s.snap(road, fix(p, i * 1000L, acc = acc, speed = v + rnd.nextGaussian() * 0.3, course = 0.0)) ?: continue
            assertTrue("never backwards at $i", snap.along >= lastAlong - 1e-9)
            lastAlong = snap.along
            if (urban) {
                rawErr += alongNoise * alongNoise
                shownErr += (snap.along - truth) * (snap.along - truth)
                n++
            }
        }
        assertTrue(n > 90)
        val rawRms = sqrt(rawErr / n)
        val shownRms = sqrt(shownErr / n)
        assertTrue("shown ${shownRms.toInt()} m vs raw ${rawRms.toInt()} m", shownRms < rawRms * 0.6)
    }

    @Test
    fun withoutAccuracyFerrostarsPositionIsTakenAsItIs() {
        // Ferrostar's simulator: no accuracy, no speed. The car must not lag behind it.
        val s = RouteSnapper()
        for (i in 0..30) {
            val along = i * 12.0
            val snap = s.snap(road, fix(towards(AMSTERDAM, 0.0, along), i * 1000L, acc = null))!!
            assertTrue(abs(snap.along - along) < 0.5)
        }
    }

    // ---- Between the line and the fix: hysteresis (a service road about as far as the tolerance) ----

    /** On the line at 300 m, moving north at 14 m/s. */
    private fun onTheLine(): RouteSnapper = RouteSnapper().also {
        assertNotNull(it.snap(road, fix(towards(AMSTERDAM, 0.0, 300.0), 0, acc = 5.0, speed = 14.0, course = 0.0)))
    }

    @Test
    fun movingAlongBesideTheRouteTheCarStaysOnTheLine() {
        val s = onTheLine()
        // 35 m beside it (beyond a 5 m fix's 25 m), moving the way the route goes: guidance keeps it on its route.
        for (i in 1..20) {
            val snap = s.snap(road, fix(offset(towards(AMSTERDAM, 0.0, 300.0 + i * 14), 35.0, 0.0), i * 1000L, acc = 5.0, speed = 14.0, course = 0.0, courseAcc = 3.0))
            assertNotNull("fix $i", snap)
        }
    }

    @Test
    fun crossingAwayLeavesTheLineOnTheSecondFixOrAtOnceWellBeyond() {
        val s = onTheLine()
        // 30 m off (tolerance 25 m, margin 10 m), heading away at 30 degrees: one fix is not enough...
        assertNotNull(s.snap(road, fix(offset(towards(AMSTERDAM, 0.0, 314.0), 30.0, 0.0), 1000, acc = 5.0, speed = 14.0, course = 30.0)))
        // ...the second leaves.
        assertNull(s.snap(road, fix(offset(towards(AMSTERDAM, 0.0, 326.0), 34.0, 0.0), 2000, acc = 5.0, speed = 14.0, course = 30.0)))
        // Well beyond the tolerance: at once.
        val t = onTheLine()
        assertNull(t.snap(road, fix(offset(towards(AMSTERDAM, 0.0, 314.0), 40.0, 0.0), 1000, acc = 5.0, speed = 14.0, course = 30.0)))
    }

    @Test
    fun offTheLineOneCloseFixDoesNotBringTheCarBack() {
        val s = RouteSnapper()
        // Driving along a service road 30 m east of the route: shown there.
        var t = 0L
        var n = 300.0
        fun at(east: Double) = s.snap(road, fix(offset(towards(AMSTERDAM, 0.0, n), east, 0.0), t, acc = 5.0, speed = 14.0, course = 0.0, courseAcc = 3.0)).also {
            t += 1000
            n += 14
        }
        repeat(5) { assertNull(at(30.0)) }
        // Drawn beside the route at the service road's offset, not at each fix's error.
        assertEquals(30.0, road.project(s.beside!!)!!.offsetM, 1.0)
        // One fix pulled 8 m from the route: still on the service road.
        assertNull(at(8.0))
        assertNull(at(30.0))
        // Back on the route for real: on the line within a few fixes.
        val back = (1..6).map { at(0.0) != null }
        assertTrue("$back", back.last() && back.indexOf(true) in 1..4)
    }
}
