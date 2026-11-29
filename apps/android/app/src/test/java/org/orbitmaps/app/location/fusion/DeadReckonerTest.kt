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
import kotlin.math.exp

class DeadReckonerTest {
    private val road = Scenarios.straight(DELHI, 5_000.0, 90.0)

    /** Drive east at [v] m/s on [road] up to [alongM], one fix per second ending at monotonic time [endMs]. */
    private fun driveInto(dr: DeadReckoner, alongM: Double, v: Double, endMs: Long) {
        for (k in 4 downTo 0) {
            val t = endMs - k * 1000
            dr.onFix(road, fix(towards(DELHI, 90.0, alongM - k * v), 1_700_000_000_000 + t, acc = 6.0, speed = v, course = 90.0), t)
        }
    }

    @Test
    fun aTunnelIsBridgedAtTheLastSpeedDecaying() {
        val dr = DeadReckoner()
        driveInto(dr, 1_000.0, 20.0, 100_000)
        assertNull("a late fix is not an outage", dr.estimate(road, 101_000))
        assertNull(dr.estimate(road, 102_400))
        val e = dr.estimate(road, 103_000)!!
        val expected = 1_000 + 20 * 20 * (1 - exp(-3.0 / 20))
        assertEquals(expected, e.along, 0.5)
        assertTrue("on the road", haversine(e.position, towards(DELHI, 90.0, expected)) < 1.0)
        assertEquals(90.0, e.bearing, 0.5)
        assertEquals(20 * exp(-3.0 / 20), e.speedMps, 1e-6)
        assertTrue("Ferrostar must ignore it for step advance (32 m) and rerouting (25 m)", e.accuracyM > 32)
        assertEquals(1_700_000_103_000, e.timeMs)
        // Further in, slower, less sure.
        val later = dr.estimate(road, 130_000)!!
        assertTrue(later.along > e.along && later.speedMps < e.speedMps && later.accuracyM > e.accuracyM)
        // Long outage: give up rather than invent.
        assertNull(dr.estimate(road, 146_000))
    }

    @Test
    fun theNextRealFixResumesAndRearmsTheOutage() {
        val dr = DeadReckoner()
        driveInto(dr, 1_000.0, 15.0, 100_000)
        assertNotNull(dr.estimate(road, 105_000))
        dr.onFix(road, fix(towards(DELHI, 90.0, 1_080.0), 1_700_000_106_000, acc = 5.0, speed = 15.0), 106_000)
        assertNull(dr.estimate(road, 107_000))
        assertEquals(1_080 + 15 * 20 * (1 - exp(-3.0 / 20)), dr.estimate(road, 109_000)!!.along, 0.5)
    }

    @Test
    fun itStopsShortOfTheNextManeuver() {
        val l = Scenarios.lShaped(AMSTERDAM, 1_000.0)
        val dr = DeadReckoner()
        dr.onFix(l, fix(towards(AMSTERDAM, 0.0, 950.0), 0, acc = 5.0, speed = 15.0), 0)
        val e = dr.estimate(l, 20_000)!!
        // The turn is at 1000 m: whether the car took it is unknown, so the estimate waits before it.
        assertEquals(990.0, e.along, 0.5)
        assertEquals(0.0, e.speedMps, 1e-9)
        assertTrue(e.position.lon - AMSTERDAM.lon < 1e-6)
    }

    @Test
    fun neverAnEstimateOffTheRoute() {
        val dr = DeadReckoner()
        // The last fix was 120 m off the road (a detour Ferrostar has not caught yet).
        dr.onFix(road, fix(offset(towards(DELHI, 90.0, 1_000.0), 0.0, 120.0), 0, acc = 5.0, speed = 15.0), 0)
        assertNull(dr.estimate(road, 5_000))
        // Nor from a poor fix, nor without a route, nor on a route other than the anchor's.
        dr.onFix(road, fix(towards(DELHI, 90.0, 1_000.0), 0, acc = 90.0, speed = 15.0), 0)
        assertNull(dr.estimate(road, 5_000))
        dr.onFix(road, fix(towards(DELHI, 90.0, 1_000.0), 0, acc = 5.0, speed = 15.0), 0)
        assertNull(dr.estimate(null, 5_000))
        assertNull(dr.estimate(Scenarios.straight(DELHI, 5_000.0, 90.0), 5_000))
        assertNotNull(dr.estimate(road, 5_000))
    }

    @Test
    fun aStaleCachedFixDoesNotAnchor() {
        val dr = DeadReckoner()
        // getLastKnownLocation on start: taken a minute before it arrived.
        dr.onFix(road, fix(towards(DELHI, 90.0, 1_000.0), 0, acc = 5.0, speed = 15.0), monoMs = 40_000, nowMonoMs = 100_000)
        assertNull(dr.estimate(road, 103_000))
    }

    @Test
    fun estimatedFixesDoNotReanchor() {
        val dr = DeadReckoner()
        driveInto(dr, 1_000.0, 20.0, 100_000)
        val e = dr.estimate(road, 104_000)!!
        // Ferrostar hands an estimate back as a fix: it must not restart the outage clock.
        dr.onFix(road, fix(e.position, e.timeMs, acc = e.accuracyM, speed = e.speedMps, estimated = true), 104_000)
        assertNotNull(dr.estimate(road, 105_000))
    }
}
