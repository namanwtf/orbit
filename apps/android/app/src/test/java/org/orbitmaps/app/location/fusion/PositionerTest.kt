package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Scenarios.AMSTERDAM
import org.orbitmaps.app.location.fusion.Scenarios.DELHI
import org.orbitmaps.app.location.fusion.Scenarios.fix
import org.orbitmaps.app.location.fusion.Scenarios.jitter
import org.orbitmaps.app.location.fusion.Scenarios.offset
import org.orbitmaps.app.location.fusion.Scenarios.towards
import java.util.Random
import kotlin.math.abs

/** Whole fix sequences through the pipeline, as the view model runs it while navigating. */
class PositionerTest {
    private fun hint(p: LngLat, along: Double, off: Boolean = false) = Positioner.RouteHint(p, along, off)

    @Test
    fun redLightGivesTheSameOutputSoNothingRedraws() {
        val route = Scenarios.straight(AMSTERDAM)
        val pos = Positioner()
        val rnd = Random(11)
        val out = mutableListOf<Positioned>()
        var d = 100.0
        var t = 0L
        repeat(10) {
            d += 12.0
            t += 1000
            val p = towards(AMSTERDAM, 0.0, d)
            out += pos.update(fix(p, t, acc = 4.0, speed = 12.0, course = 0.0, courseAcc = 5.0), route, hint(p, d))
        }
        // Stopped at the light for 45 s: ±2 m of jitter, Doppler noise, the course spinning at random.
        val stoppedAt = towards(AMSTERDAM, 0.0, d)
        repeat(45) {
            t += 1000
            val p = jitter(rnd, stoppedAt, 2.0)
            out += pos.update(fix(p, t, acc = 5.0, speed = rnd.nextDouble() * 0.3, course = rnd.nextDouble() * 360, courseAcc = 120.0), route, hint(p, d))
        }
        val standing = out.subList(10, 55)
        assertFalse(standing.first().held)
        val held = standing.drop(1)
        assertTrue(held.all { it.held && it.speedMps == 0.0 && it.snapped })
        // From the second held fix on it is the very same object: no new HUD, no camera move.
        held.drop(1).forEach { assertSame(held[0], it) }
        assertEquals(0.0, angleDelta(0.0, held[0].heading!!), 0.5)
        // Green: off it goes again.
        t += 1000
        val go = towards(AMSTERDAM, 0.0, d + 3)
        val moving = pos.update(fix(go, t, acc = 4.0, speed = 3.0, course = 0.0, courseAcc = 10.0), route, hint(go, d + 3))
        assertFalse(moving.held)
        assertTrue(moving.along!! >= held[0].along!!)
    }

    @Test
    fun aTunnelIsBridgedOnTheRouteAndMarkedEstimated() {
        // The provider's reckoner and the view model's positioner, fed as in the app.
        val route = Scenarios.straight(DELHI, 4_000.0, 45.0)
        val dr = DeadReckoner()
        val pos = Positioner()
        val v = 16.0
        var along = 500.0
        for (i in 0..5) {
            val p = towards(DELHI, 45.0, along)
            val f = fix(p, 1_000_000L + i * 1000, acc = 5.0, speed = v, course = 45.0, courseAcc = 4.0)
            dr.onFix(route, f, i * 1000L)
            val shown = pos.update(f, route, hint(p, along))
            assertFalse(shown.estimated)
            along += v
        }
        // Into the tunnel: no fixes. Estimates every second after the outage starts.
        var lastAlong = pos.last!!.along!!
        var estimates = 0
        for (now in 6_000L..40_000L step 1000) {
            val e = dr.estimate(route, now) ?: continue
            estimates++
            val f = fix(e.position, e.timeMs, acc = e.accuracyM, speed = e.speedMps, course = e.bearing, estimated = true)
            val shown = pos.update(f, route, hint(e.position, e.along))
            assertTrue(shown.estimated && shown.snapped)
            assertTrue("moves on along the route", shown.along!! > lastAlong)
            assertTrue("on the route line", haversine(shown.position, route.pointAt(shown.along)) < 0.5)
            lastAlong = shown.along
        }
        assertTrue(estimates >= 30)
        // Out of the tunnel: the next good fix is measured again.
        val exit = towards(DELHI, 45.0, lastAlong + 20)
        val f = fix(exit, 1_000_000L + 41_000, acc = 6.0, speed = 14.0, course = 45.0, courseAcc = 5.0)
        dr.onFix(route, f, 41_000)
        val out = pos.update(f, route, hint(exit, lastAlong + 20))
        assertFalse(out.estimated)
        assertEquals(lastAlong + 20, out.along!!, 1.0)
        assertNull(dr.estimate(route, 42_000))
    }

    @Test
    fun uTurnOffTheRouteShowsTheRawFixAndTheCourse() {
        val route = Scenarios.straight(AMSTERDAM)
        val pos = Positioner()
        var t = 0L
        for (i in 0..5) {
            val p = towards(AMSTERDAM, 0.0, 300.0 + i * 10)
            pos.update(fix(p, t, acc = 5.0, speed = 10.0, course = 0.0, courseAcc = 5.0), route, hint(p, 300.0 + i * 10))
            t += 1000
        }
        // U-turn into a side street: Ferrostar flags the deviation.
        val courses = listOf(60.0, 120.0, 180.0, 180.0, 180.0)
        var p = offset(towards(AMSTERDAM, 0.0, 355.0), 20.0, 0.0)
        var last: Positioned? = null
        for (c in courses) {
            p = towards(p, c, 8.0)
            last = pos.update(fix(p, t, acc = 5.0, speed = 6.0, course = c, courseAcc = 8.0), route, hint(p, 355.0, off = true))
            assertFalse(last.snapped)
            assertEquals(p, last.position)
            t += 1000
        }
        assertEquals(HeadingSource.COURSE, last!!.headingSource)
        assertTrue(abs(angleDelta(last.heading!!, 180.0)) < 10)
    }

    @Test
    fun lowAccuracyUrbanFixesStayOnTheRouteAndMoveSmoothly() {
        val route = Scenarios.straight(DELHI, 3_000.0, 0.0)
        val pos = Positioner()
        val rnd = Random(5)
        var maxJump = 0.0
        var prev: Positioned? = null
        for (i in 0..90) {
            val truth = 100 + i * 9.0
            val p = offset(towards(DELHI, 0.0, truth + rnd.nextGaussian() * 30), rnd.nextGaussian() * 15, 0.0)
            val shown = pos.update(fix(p, i * 1000L, acc = 45.0 + rnd.nextDouble() * 20, speed = 9.0, course = rnd.nextGaussian() * 40, courseAcc = 50.0), route, hint(p, truth))
            assertTrue(shown.snapped)
            // Poor bearing accuracy: the route's bearing, not the wandering course.
            assertEquals(HeadingSource.ROUTE, shown.headingSource)
            prev?.let { maxJump = maxOf(maxJump, abs(shown.along!! - it.along!!)) }
            prev = shown
        }
        // 9 m/s at 1 Hz: the shown car steps a few metres either side of 9, never 30-60 m like the raw fixes.
        assertTrue("max step $maxJump m", maxJump < 30)
    }

    @Test
    fun browsingWithoutARouteGivesTheCourseOrNoHeading() {
        val pos = Positioner()
        val moving = pos.update(fix(AMSTERDAM, 0, acc = 5.0, speed = 8.0, course = 270.0, courseAcc = 6.0))
        assertEquals(270.0, moving.heading!!, 1e-9)
        assertFalse(moving.snapped)
        // Walking slowly: no course to trust, no route, no compass on a north-up map: none.
        val walking = pos.update(fix(towards(AMSTERDAM, 270.0, 1.5), 1000, acc = 5.0, speed = 1.4, course = 200.0, courseAcc = 40.0))
        assertNull(walking.heading)
        assertEquals(HeadingSource.NONE, walking.headingSource)
        assertTrue(pos.wantsCompass)
    }

    @Test
    fun aRerouteWhileStandingStartsAfreshOnTheNewLine() {
        val old = Scenarios.straight(AMSTERDAM)
        val pos = Positioner()
        val p = towards(AMSTERDAM, 0.0, 400.0)
        pos.update(fix(p, 0, speed = 0.0), old, hint(p, 400.0))
        assertTrue(pos.update(fix(p, 1000, speed = 0.1), old, hint(p, 400.0)).held)
        // The new route starts where the car stands and leads east.
        val new = Scenarios.straight(p, 2_000.0, 90.0)
        val out = pos.update(fix(p, 2000, speed = 0.1), new, hint(p, 0.0))
        assertFalse("not the old line's held position", out.held)
        assertEquals(0.0, out.along!!, 1.0)
    }

    @Test
    fun aRepeatedFixGivesTheSameAnswer() {
        val route = Scenarios.straight(AMSTERDAM)
        val pos = Positioner()
        val p = towards(AMSTERDAM, 0.0, 200.0)
        val f = fix(p, 5000, acc = 5.0, speed = 10.0, course = 0.0, courseAcc = 5.0)
        val a = pos.update(f, route, hint(p, 200.0))
        assertSame(a, pos.update(f, route, hint(p, 200.0)))
    }

    @Test
    fun aCarJudgedOnAnotherRoadIsDrawnOnItNotOnTheRoute() {
        val route = Scenarios.straight(DELHI)
        val pos = Positioner()
        // 18 m beside the route, well within its tolerance: on the line as before...
        val p = offset(towards(DELHI, 0.0, 400.0), -18.0, 0.0)
        val f = fix(p, 1000, acc = 10.0, speed = 15.0, course = 0.0, courseAcc = 5.0)
        assertTrue(pos.update(f, route, hint(towards(DELHI, 0.0, 400.0), 400.0)).snapped)
        // ...unless the car is judged on the service road there: drawn on it, heading its way.
        val onService = offset(towards(DELHI, 0.0, 415.0), -20.0, 0.0)
        val g = fix(offset(towards(DELHI, 0.0, 415.0), -18.0, 0.0), 2000, acc = 10.0, speed = 15.0)
        val out = pos.update(g, route, Positioner.RouteHint(towards(DELHI, 0.0, 415.0), 415.0, false, road = onService, roadBearing = 3.0))
        assertFalse(out.snapped)
        assertNull(out.along)
        assertEquals(onService, out.position)
        assertEquals(HeadingSource.ROUTE, out.headingSource)
        assertEquals(3.0, out.heading!!, 0.5)
    }
}
