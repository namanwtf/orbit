package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.fusion.Scenarios.AMSTERDAM
import org.orbitmaps.app.location.fusion.Scenarios.DELHI
import org.orbitmaps.app.location.fusion.Scenarios.fix
import org.orbitmaps.app.location.fusion.Scenarios.jitter
import org.orbitmaps.app.location.fusion.Scenarios.towards
import java.util.Random

class StationaryDeadbandTest {
    @Test
    fun redLightJitterIsHeldUntilTheCarDrivesOff() {
        val db = StationaryDeadband()
        val rnd = Random(7)
        var t = 0L
        var d = 0.0
        val held = mutableListOf<Boolean>()
        // Approach at 10 m/s, brake, stand 30 s with ±2 m jitter and Doppler noise, drive off.
        val speeds = List(10) { 10.0 } + listOf(8.0, 6.0, 4.0, 2.0, 0.6) + List(30) { rnd.nextDouble() * 0.4 } + listOf(2.5, 5.0, 8.0)
        for (v in speeds) {
            if (v >= 1) d += v
            t += 1000
            val p = if (v < 1) jitter(rnd, towards(AMSTERDAM, 0.0, d), 2.0) else towards(AMSTERDAM, 0.0, d)
            held += db.update(fix(p, t, acc = 5.0, speed = v, course = 0.0))
        }
        assertTrue("driving is never held", held.take(14).none { it })
        assertFalse("the stopping fix is still shown", held[14])
        assertTrue("every standing fix after it is held", held.subList(15, 45).all { it })
        assertFalse("driving off releases at once with a good fix", held[45])
        assertFalse(held[46])
    }

    @Test
    fun oneNoisyFastFixDoesNotWakeTheMap() {
        val db = StationaryDeadband()
        val p = DELHI
        db.update(fix(p, 0, acc = 40.0, speed = 0.2))
        assertTrue(db.update(fix(p, 1000, acc = 40.0, speed = 0.3)))
        // An urban-canyon spike: fast, but poor accuracy and alone.
        assertTrue(db.update(fix(p, 2000, acc = 40.0, speed = 2.6)))
        assertTrue(db.update(fix(p, 3000, acc = 40.0, speed = 0.1)))
        // Two fast fixes in a row are a real start.
        assertTrue(db.update(fix(p, 4000, acc = 40.0, speed = 2.6)))
        assertFalse(db.update(fix(p, 5000, acc = 40.0, speed = 3.0)))
    }

    @Test
    fun creepingForwardBeyondTheJitterRadiusReleases() {
        val db = StationaryDeadband()
        db.update(fix(AMSTERDAM, 0, acc = 3.0, speed = 0.5))
        var released = -1
        for (i in 1..20) {
            if (!db.update(fix(towards(AMSTERDAM, 0.0, i * 0.9), i * 1000L, acc = 3.0, speed = 0.8))) {
                released = i
                break
            }
        }
        // Radius 5 m (accuracy 3 m, minimum 5): released past 7.5 m, i.e. the 9th fix (8.1 m).
        assertEquals(9, released)
        assertFalse(db.holding)
    }

    @Test
    fun withoutDopplerSpeedMovingFixesAreNeverHeld() {
        val db = StationaryDeadband()
        // Ferrostar's simulator gives no speed: 10 m between fixes is driving.
        for (i in 0..20) assertFalse(db.update(fix(towards(AMSTERDAM, 0.0, i * 10.0), i * 1000L, acc = null)))
        // Then it stops on the spot.
        val stop = towards(AMSTERDAM, 0.0, 200.0)
        assertFalse(db.update(fix(stop, 21_000, acc = null)))
        assertTrue(db.update(fix(stop, 22_000, acc = null)))
        assertTrue(db.update(fix(stop, 23_000, acc = null)))
        // And drives on.
        assertFalse(db.update(fix(towards(stop, 0.0, 12.0), 24_000, acc = null)))
    }

    @Test
    fun resetForgetsTheStop() {
        val db = StationaryDeadband()
        db.update(fix(AMSTERDAM, 0, speed = 0.0))
        assertTrue(db.update(fix(AMSTERDAM, 1000, speed = 0.0)))
        db.reset()
        assertFalse(db.holding)
        assertFalse(db.update(fix(AMSTERDAM, 2000, speed = 0.0)))
    }
}
