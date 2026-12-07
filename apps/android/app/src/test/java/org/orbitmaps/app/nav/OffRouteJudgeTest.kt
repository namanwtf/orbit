package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Scenarios

class OffRouteJudgeTest {
    private val o = LngLat(77.326, 28.570)
    private fun p(e: Double, n: Double) = Scenarios.offset(o, e, n)
    private fun fix(e: Double, n: Double, acc: Double = 5.0, course: Double? = null, speed: Double = 0.0) =
        StepCatchUp.Probe(p(e, n), acc, course, speed)

    /** North 500 m, then east 500 m. */
    private val steps = listOf(listOf(p(0.0, 0.0), p(0.0, 500.0)), listOf(p(0.0, 500.0), p(500.0, 500.0)))

    @Test
    fun theCorridorIsTheThresholdOrWiderWithBadAccuracy() {
        assertEquals(50.0, OffRouteJudge.corridorM(50.0, 5.0), 0.0)
        assertEquals(75.0, OffRouteJudge.corridorM(50.0, 40.0), 0.0)
    }

    @Test
    fun insideTheCorridorIsNeverOff() {
        assertFalse(OffRouteJudge.isOff(steps, fix(45.0, 200.0), 50.0))
        assertFalse(OffRouteJudge.isOff(steps, fix(300.0, 455.0), 50.0))
        assertTrue(OffRouteJudge.isOff(steps, fix(60.0, 200.0), 50.0))
    }

    @Test
    fun aPoorFixNeedsToBeFartherOff() {
        assertTrue(OffRouteJudge.isOff(steps, fix(60.0, 200.0, acc = 10.0), 50.0))
        assertFalse(OffRouteJudge.isOff(steps, fix(60.0, 200.0, acc = 40.0), 50.0))
    }

    @Test
    fun drivingAlongBesideTheRouteGetsMoreRoom() {
        // 60 m beside, moving the way the route goes: a parallel road or sideways drift.
        assertFalse(OffRouteJudge.isOff(steps, fix(60.0, 200.0, course = 5.0, speed = 15.0), 50.0))
        assertTrue(OffRouteJudge.isOff(steps, fix(80.0, 200.0, course = 5.0, speed = 15.0), 50.0))
        // Across it, or too slow for a course: no extra room.
        assertTrue(OffRouteJudge.isOff(steps, fix(60.0, 200.0, course = 90.0, speed = 15.0), 50.0))
        assertTrue(OffRouteJudge.isOff(steps, fix(60.0, 200.0, course = 5.0, speed = 2.0), 50.0))
    }

    @Test
    fun straightOnPastTheExitGetsNoExtraRoom() {
        // Missed the right turn and kept going north: nearest to the turn itself.
        assertTrue(OffRouteJudge.isOff(steps, fix(0.0, 560.0, course = 0.0, speed = 15.0), 50.0))
    }

    @Test
    fun noStepsIsNotOff() {
        assertFalse(OffRouteJudge.isOff(emptyList(), fix(500.0, 0.0), 50.0))
        assertFalse(OffRouteJudge.isOff(listOf(listOf(p(0.0, 0.0))), fix(500.0, 0.0), 50.0))
    }
}
