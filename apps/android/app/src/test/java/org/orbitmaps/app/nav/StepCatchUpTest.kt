package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Scenarios

class StepCatchUpTest {
    private val o = LngLat(77.326, 28.570)
    private fun p(e: Double, n: Double) = Scenarios.offset(o, e, n)
    private fun probe(e: Double, n: Double, acc: Double = 6.0, course: Double? = 0.0, speed: Double = 12.0) =
        StepCatchUp.Probe(p(e, n), acc, course, speed)

    /** Step 0 north on a service road 35 m east, step 1 a slip road west, step 2 north on the expressway. */
    private val steps = listOf(
        listOf(p(35.0, 0.0), p(35.0, 200.0)),
        listOf(p(35.0, 200.0), p(0.0, 230.0)),
        listOf(p(0.0, 230.0), p(0.0, 2_000.0)),
    )

    @Test
    fun onTheCurrentStepNothingHappens() {
        val c = StepCatchUp()
        repeat(5) { assertEquals(0, c.onFix(steps, probe(35.0, 50.0 + it * 12))) }
    }

    @Test
    fun aCarOnALaterStepMovesGuidanceOnAfterTwoFixes() {
        val c = StepCatchUp()
        assertEquals(0, c.onFix(steps, probe(1.0, 300.0)))
        assertEquals(2, c.onFix(steps, probe(-2.0, 312.0)))
        // Guidance moved on: the next fix on the same step asks for nothing more.
        assertEquals(0, c.onFix(steps.drop(2), probe(0.0, 324.0)))
    }

    @Test
    fun oneFixOnALaterStepIsNotEnough() {
        val c = StepCatchUp()
        assertEquals(0, c.onFix(steps, probe(1.0, 300.0)))
        assertEquals(0, c.onFix(steps, probe(35.0, 150.0)))
        assertEquals(0, c.onFix(steps, probe(1.0, 320.0)))
    }

    @Test
    fun beforeTheLaterStepStartsNothingHappens() {
        // Beside the service road, level with its start: the expressway step starts 230 m on.
        val c = StepCatchUp()
        repeat(4) { assertEquals(0, c.onFix(steps, probe(0.0, 20.0 + it * 12))) }
    }

    @Test
    fun aBadFixSaysNothing() {
        val c = StepCatchUp()
        repeat(4) { assertEquals(0, c.onFix(steps, probe(0.0, 300.0 + it * 12, acc = 40.0))) }
    }

    @Test
    fun movingAgainstTheLaterStepIsNotOnIt() {
        val c = StepCatchUp()
        repeat(4) { assertEquals(0, c.onFix(steps, probe(0.0, 300.0 - it * 12, course = 180.0))) }
        // Standing (no trusted course): position alone decides.
        assertEquals(2, c.laterStep(steps, probe(0.0, 300.0, course = 180.0, speed = 0.5)))
    }

    @Test
    fun theOtherCarriagewayOfAUTurnRouteIsNotTakenOnTheWayOut() {
        // Out north on x = 0, U-turn, back south on x = 20.
        val uturn = listOf(
            listOf(p(0.0, 0.0), p(0.0, 500.0)),
            listOf(p(0.0, 500.0), p(20.0, 500.0)),
            listOf(p(20.0, 500.0), p(20.0, 0.0)),
        )
        val c = StepCatchUp()
        // Pulled 12 m towards the other carriageway, still heading north.
        repeat(4) { assertEquals(0, c.onFix(uturn, probe(12.0, 200.0 + it * 12))) }
        // Without a course (slow), not clearly closer to the way back than to the way out: nothing.
        assertNull(c.laterStep(uturn, probe(12.0, 200.0, speed = 0.0)))
    }

    @Test
    fun crawlingTowardsAUTurnGapWithTheFixOnTheOtherCarriagewayKeepsTheUTurn() {
        // Out north on x = 0, U-turn through a median gap, back south on x = 18.
        val uturn = listOf(
            listOf(p(0.0, 0.0), p(0.0, 500.0)),
            listOf(p(0.0, 500.0), p(18.0, 500.0)),
            listOf(p(18.0, 500.0), p(18.0, 0.0)),
        )
        val c = StepCatchUp()
        // A queue for the gap at walking pace (no trusted course), the fixes pulled onto the way back.
        repeat(4) { assertEquals(0, c.onFix(uturn, probe(16.0, 380.0 + it, acc = 8.0, course = 0.0, speed = 1.0))) }
        assertNull(c.laterStep(uturn, probe(18.0, 380.0, acc = 8.0, course = null, speed = 0.0)))
        // Having turned and driving south on the way back, it does move on.
        val d = StepCatchUp()
        assertEquals(0, d.onFix(uturn, probe(18.0, 400.0, course = 180.0)))
        assertEquals(2, d.onFix(uturn, probe(18.0, 388.0, course = 180.0)))
    }

    @Test
    fun aRouteThatChangedStartsTheCountAgain() {
        val c = StepCatchUp()
        assertEquals(0, c.onFix(steps, probe(1.0, 300.0)))
        // Ferrostar passed a step by itself in between.
        assertEquals(0, c.onFix(steps.drop(1), probe(1.0, 312.0)))
        assertEquals(1, c.onFix(steps.drop(1), probe(1.0, 324.0)))
    }

    @Test
    fun projectionMeasuresAlongAndOff() {
        val line = listOf(p(0.0, 0.0), p(0.0, 100.0), p(100.0, 100.0))
        val pr = StepCatchUp.project(line, p(10.0, 50.0))!!
        assertEquals(50.0, pr.along, 0.5)
        assertEquals(10.0, pr.offset, 0.2)
        assertEquals(0.0, pr.bearing, 0.5)
        assertEquals(200.0, pr.length, 0.5)
        assertNull(StepCatchUp.project(listOf(p(0.0, 0.0)), p(1.0, 1.0)))
    }
}
