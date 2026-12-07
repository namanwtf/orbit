package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.fusion.Scenarios.AMSTERDAM
import org.orbitmaps.app.location.fusion.Scenarios.fix
import org.orbitmaps.app.location.fusion.Scenarios.jitter
import org.orbitmaps.app.location.fusion.Scenarios.towards
import org.orbitmaps.app.nav.TravelMode
import java.util.Random

/** Positioning per travel mode: a walker is never frozen, a car behaves exactly as before. */
class PositioningProfileTest {
    private val road = Scenarios.straight()

    // ---- The car's numbers stay the pipeline's defaults ---------------------------------------

    @Test
    fun aCarAndATwoWheelerKeepTheDefaults() {
        assertSame(PositioningProfile.DRIVE, PositioningProfile.of(TravelMode.DRIVE))
        assertSame(PositioningProfile.DRIVE, PositioningProfile.of(TravelMode.TWO_WHEELER))
        val d = PositioningProfile.DRIVE
        assertEquals(1.0, d.stillEnterMps, 0.0)
        assertEquals(1.8, d.stillExitMps, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, d.stillMaxCreepM, 0.0)
        assertNull(d.compassFirstBelowMps)
        assertNull(d.reverseAfterM)
        val snapper = d.positioner().snapper
        for (acc in listOf(1.0, 5.0, 12.0, 20.0, 35.0, 200.0)) {
            assertEquals("tolerance at $acc m", RouteSnapper.toleranceM(acc), snapper.tolerance(acc), 1e-9)
        }
    }

    @Test
    fun aCarBuiltFromTheProfileHoldsAndReleasesAsTheDefaultPipeline() {
        val rnd = Random(5)
        val profiled = PositioningProfile.DRIVE.positioner()
        val plain = Positioner()
        var t = 0L
        var d = 0.0
        val speeds = List(10) { 10.0 } + listOf(6.0, 2.0, 0.6) + List(20) { rnd.nextDouble() * 0.5 } + listOf(1.5, 1.7, 2.5, 6.0)
        for (v in speeds) {
            if (v >= 1) d += v
            t += 1000
            val p = if (v < 1) jitter(rnd, towards(AMSTERDAM, 0.0, d), 2.0) else towards(AMSTERDAM, 0.0, d)
            val f = fix(p, t, acc = 6.0, speed = v, course = 0.0, courseAcc = 5.0)
            val a = profiled.update(f, road)
            val b = plain.update(f, road)
            assertEquals("held at ${t / 1000} s", b.held, a.held)
            assertEquals(b.position, a.position)
            assertEquals(b.heading, a.heading)
        }
    }

    // ---- On foot -----------------------------------------------------------------------------

    /** Walk, pause with jitter, walk on: the fixes after the pause, held or not. */
    private fun walkPauseWalk(pos: Positioner, acc: Double, walkMps: Double = 1.3): List<Boolean> {
        val rnd = Random(9)
        var t = 0L
        var d = 100.0
        val held = mutableListOf<Boolean>()
        repeat(10) {
            d += walkMps * 2
            t += 2000
            pos.update(fix(towards(AMSTERDAM, 0.0, d), t, acc = acc, speed = walkMps), road)
        }
        // Waiting at a crossing for 30 s.
        repeat(15) {
            t += 2000
            pos.update(fix(jitter(rnd, towards(AMSTERDAM, 0.0, d), 2.0), t, acc = acc, speed = rnd.nextDouble() * 0.3), road)
        }
        repeat(10) {
            d += walkMps * 2
            t += 2000
            held += pos.update(fix(towards(AMSTERDAM, 0.0, d), t, acc = acc, speed = walkMps), road).held
        }
        return held
    }

    @Test
    fun aCarsNumbersFreezeAWalkerAfterAPause() {
        // The old behaviour, kept for cars: 1.3 m/s never ends the hold, only a long creep does.
        val held = walkPauseWalk(PositioningProfile.DRIVE.positioner(), acc = 8.0)
        assertTrue(held.take(3).all { it })
    }

    @Test
    fun aWalkerMovesOnAtOnceAfterAPause() {
        val held = walkPauseWalk(PositioningProfile.WALK.positioner(), acc = 8.0)
        assertTrue("held after the pause: $held", held.none { it })
    }

    @Test
    fun aWalkerWithPoorFixesIsReleasedByAShortCreep() {
        val db = StationaryDeadband(enterSpeedMps = 0.4, exitSpeedMps = 0.8, maxCreepM = 5.0)
        db.update(fix(AMSTERDAM, 0, acc = 30.0, speed = 0.1))
        assertTrue(db.holding)
        // Poor accuracy (no single fast fix counts) and a slow Doppler speed: the creep decides.
        assertTrue(db.update(fix(towards(AMSTERDAM, 0.0, 3.0), 2000, acc = 30.0, speed = 0.6)))
        assertFalse(db.update(fix(towards(AMSTERDAM, 0.0, 6.0), 4000, acc = 30.0, speed = 0.6)))
        // The car's deadband would hold that walker until 37.5 m.
        val car = StationaryDeadband()
        car.update(fix(AMSTERDAM, 0, acc = 30.0, speed = 0.1))
        assertTrue(car.update(fix(towards(AMSTERDAM, 0.0, 30.0), 2000, acc = 30.0, speed = 0.6)))
    }

    @Test
    fun aStandingWalkerIsStillHeld() {
        val pos = PositioningProfile.WALK.positioner()
        val rnd = Random(2)
        val p = towards(AMSTERDAM, 0.0, 300.0)
        pos.update(fix(p, 0, acc = 5.0, speed = 0.2), road)
        var held = 0
        for (i in 1..20) {
            if (pos.update(fix(jitter(rnd, p, 1.5), i * 2000L, acc = 5.0, speed = rnd.nextDouble() * 0.3), road).held) held++
        }
        assertTrue("held $held of 20", held >= 18)
    }

    @Test
    fun onFootTheSnapToleranceIsNarrower() {
        val s = PositioningProfile.WALK.positioner().snapper
        assertEquals(15.0, s.tolerance(5.0), 1e-9)
        assertEquals(35.0, s.tolerance(20.0), 1e-9)
        assertEquals(40.0, s.tolerance(200.0), 1e-9)
        // A footpath 30 m off the route with a good fix is not drawn on the route.
        val p = Scenarios.offset(towards(AMSTERDAM, 0.0, 500.0), 30.0, 0.0)
        assertNull(s.snap(road, fix(p, 0, acc = 8.0, speed = 1.3)))
    }

    @Test
    fun aWalkerGoingBackIsShownGoingBack() {
        val s = PositioningProfile.WALK.positioner().snapper
        s.snap(road, fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 1.3))
        // A few metres of jitter back: held where it was.
        assertEquals(500.0, s.snap(road, fix(towards(AMSTERDAM, 0.0, 496.0), 2000, acc = 5.0, speed = 1.3))!!.along, 0.5)
        // Walked back 10 m (no course on foot): shown.
        assertEquals(490.0, s.snap(road, fix(towards(AMSTERDAM, 0.0, 490.0), 4000, acc = 5.0, speed = 1.3))!!.along, 0.5)
        // A car's snapper keeps the car where it was for the same fixes.
        val car = RouteSnapper()
        car.snap(road, fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 1.3))
        assertEquals(500.0, car.snap(road, fix(towards(AMSTERDAM, 0.0, 490.0), 2000, acc = 5.0, speed = 1.3))!!.along, 0.5)
    }

    @Test
    fun onFootTheCompassShowsWhereTheWalkerFaces() {
        val walk = PositioningProfile.WALK.positioner()
        val compass = CompassReading(180.0, 10.0, 2000)
        walk.update(fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 1.3), road)
        val p = walk.update(fix(towards(AMSTERDAM, 0.0, 502.6), 2000, acc = 5.0, speed = 1.3), road, compass = compass)
        assertEquals(HeadingSource.COMPASS, p.headingSource)
        assertTrue("the compass is kept on while walking", walk.wantsCompass)
        // A car on the route at the same speed keeps the route bearing and no compass.
        val car = PositioningProfile.DRIVE.positioner()
        car.update(fix(towards(AMSTERDAM, 0.0, 500.0), 0, acc = 5.0, speed = 1.3), road)
        val c = car.update(fix(towards(AMSTERDAM, 0.0, 502.6), 2000, acc = 5.0, speed = 1.3), road, compass = compass)
        assertEquals(HeadingSource.ROUTE, c.headingSource)
        assertFalse(car.wantsCompass)
    }

    @Test
    fun onFootWithoutACompassTheRouteBearingStays() {
        val h = HeadingArbiter(compassFirstBelowMps = 2.5)
        assertEquals(30.0, h.update(0, 1.3, null, null, routeBearing = 30.0)!!, 1e-9)
        assertEquals(HeadingSource.ROUTE, h.source)
        assertTrue("asks for the compass", h.wantsCompass)
        // A stale reading does not count.
        h.update(1000, 1.3, null, null, routeBearing = 30.0, compass = CompassReading(200.0, 10.0, -10_000))
        assertEquals(HeadingSource.ROUTE, h.source)
        // Running with a good course: the course, and no compass needed.
        assertEquals(90.0, HeadingArbiter(compassFirstBelowMps = 2.5).update(0, 3.5, 90.0, 10.0, routeBearing = 30.0)!!, 1e-9)
        val fast = HeadingArbiter(compassFirstBelowMps = 2.5)
        fast.update(0, 3.5, 90.0, 10.0, routeBearing = 30.0)
        assertFalse(fast.wantsCompass)
    }

    @Test
    fun aBikeEndsItsHoldSoonerThanACarButKeepsTheCarsHeadingAndSnapping() {
        val b = PositioningProfile.of(TravelMode.BIKE)
        assertTrue(b.stillExitMps < PositioningProfile.DRIVE.stillExitMps)
        assertTrue(b.stillExitMps > PositioningProfile.WALK.stillExitMps)
        assertNull(b.compassFirstBelowMps)
        assertEquals(RouteSnapper.toleranceM(10.0), b.positioner().snapper.tolerance(10.0), 1e-9)
        val db = StationaryDeadband(b.stillEnterMps, b.stillExitMps, maxCreepM = b.stillMaxCreepM)
        db.update(fix(AMSTERDAM, 0, acc = 5.0, speed = 0.2))
        assertFalse("pushing off at 1.5 m/s", db.update(fix(AMSTERDAM, 1000, acc = 5.0, speed = 1.5)))
    }

    // ---- Browsing ----------------------------------------------------------------------------

    @Test
    fun theBrowseDotFollowsAWalkerButHoldsAStandingCar() {
        val walker = walkPauseWalk(PositioningProfile.BROWSE.positioner(), acc = 8.0)
        assertTrue("held after the pause: $walker", walker.none { it })
        val db = PositioningProfile.BROWSE.positioner().deadband
        val rnd = Random(4)
        db.update(fix(AMSTERDAM, 0, acc = 5.0, speed = 0.2))
        for (i in 1..20) {
            assertTrue(db.update(fix(jitter(rnd, AMSTERDAM, 2.0), i * 1000L, acc = 5.0, speed = rnd.nextDouble() * 0.4)))
        }
    }
}
