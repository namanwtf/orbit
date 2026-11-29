package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs

class HeadingArbiterTest {
    @Test
    fun courseWinsWhenFastWithAGoodBearing() {
        val h = HeadingArbiter()
        assertEquals(90.0, h.update(0, 10.0, 90.0, 5.0, routeBearing = 0.0)!!, 1e-9)
        assertEquals(HeadingSource.COURSE, h.source)
        assertFalse(h.wantsCompass)
    }

    @Test
    fun routeBearingWhenSlowOrTheBearingIsPoor() {
        val slow = HeadingArbiter()
        assertEquals(10.0, slow.update(0, 1.0, 90.0, 5.0, routeBearing = 10.0)!!, 1e-9)
        assertEquals(HeadingSource.ROUTE, slow.source)
        val poor = HeadingArbiter()
        assertEquals(10.0, poor.update(0, 15.0, 90.0, 60.0, routeBearing = 10.0)!!, 1e-9)
        assertEquals(HeadingSource.ROUTE, poor.source)
    }

    @Test
    fun withoutBearingAccuracyTheCourseNeedsMoreSpeed() {
        val h = HeadingArbiter()
        assertFalse(h.courseUsable(3.0, 90.0, null))
        assertTrue(h.courseUsable(6.0, 90.0, null))
        assertTrue(h.courseUsable(3.0, 90.0, 10.0))
        assertFalse(h.courseUsable(null, 90.0, 10.0))
    }

    @Test
    fun compassOnlyWhenThereIsNothingBetter() {
        val h = HeadingArbiter()
        val compass = CompassReading(200.0, 10.0, 0)
        h.update(0, 0.5, null, null, routeBearing = 30.0, compass = compass)
        assertEquals(HeadingSource.ROUTE, h.source)
        assertFalse("on the route the compass sensor is not needed", h.wantsCompass)
        val off = HeadingArbiter()
        assertEquals(200.0, off.update(0, 0.5, null, null, routeBearing = null, compass = compass)!!, 1e-9)
        assertEquals(HeadingSource.COMPASS, off.source)
        assertTrue(off.wantsCompass)
    }

    @Test
    fun noTrustworthySourceShowsNoHeading() {
        val h = HeadingArbiter()
        assertEquals(45.0, h.update(0, 10.0, 45.0, 5.0, null)!!, 1e-9)
        // Slowed down off the route, no compass (or a stale or poor one): honest "—".
        assertNull(h.update(1000, 0.5, 45.0, 5.0, null))
        assertEquals(HeadingSource.NONE, h.source)
        assertNull(h.update(2000, 0.5, null, null, null, compass = CompassReading(10.0, 10.0, -10_000)))
        assertNull(h.update(3000, 0.5, null, null, null, compass = CompassReading(10.0, 90.0, 3000)))
    }

    @Test
    fun smoothingTurnsTheShortWayRound() {
        val h = HeadingArbiter()
        h.update(0, 10.0, 350.0, 5.0, null)
        val next = h.update(1000, 10.0, 10.0, 5.0, null)!!
        // Between 350 and 10 across north, never through 180.
        assertTrue("got $next", next > 350 || next < 10)
        assertTrue(abs(angleDelta(next, 10.0)) < 20)
    }

    @Test
    fun heldStillKeepsTheHeadingUnlessTheCompassSeesATurn() {
        val h = HeadingArbiter()
        h.update(0, 10.0, 80.0, 5.0, null)
        // Standing: the GNSS course spins at random, the heading does not.
        assertEquals(80.0, h.update(1000, 0.1, 250.0, 90.0, null, held = true)!!, 1e-9)
        assertEquals(80.0, h.update(2000, 0.1, null, null, null, compass = CompassReading(90.0, 10.0, 2000), held = true)!!, 1e-9)
        assertEquals(170.0, h.update(3000, 0.1, null, null, null, compass = CompassReading(170.0, 10.0, 3000), held = true)!!, 1e-9)
        assertEquals(HeadingSource.COMPASS, h.source)
    }

    @Test
    fun uTurnFollowsTheCourseRoundTo180() {
        val h = HeadingArbiter()
        // North at speed, slow U-turn (course turns 0 → 180 at 4 m/s), away south.
        val courses = listOf(0.0, 0.0, 0.0, 30.0, 60.0, 90.0, 120.0, 150.0, 180.0, 180.0, 180.0, 180.0)
        val speeds = listOf(12.0, 10.0, 6.0, 4.0, 4.0, 4.0, 4.0, 4.0, 5.0, 8.0, 10.0, 12.0)
        val out = courses.indices.map { i -> h.update(i * 1000L, speeds[i], courses[i], 8.0, routeBearing = 0.0)!! }
        assertTrue("turning shows the turn, not the route", out.subList(4, 8).all { abs(angleDelta(it, 0.0)) > 20 })
        assertEquals(180.0, out.last(), 1.0)
        assertEquals(HeadingSource.COURSE, h.source)
    }
}
