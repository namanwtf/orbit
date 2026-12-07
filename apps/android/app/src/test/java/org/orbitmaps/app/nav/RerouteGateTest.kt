package org.orbitmaps.app.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RerouteGateTest {
    private var now = 0L
    private val gate = RerouteGate { now }

    /** One position handed to Ferrostar, [step] ms after the last; [off] when Ferrostar finds it off the route. */
    private fun fix(off: Boolean, step: Long = 1_000L, completely: Boolean = true): Boolean {
        now += step
        gate.onFix()
        // Ferrostar asks the handler only for positions off the route.
        return off && gate.shouldReroute(completely)
    }

    @Test
    fun oneStrayFixDoesNotReroute() {
        gate.startSession()
        repeat(5) { assertFalse(fix(off = false)) }
        assertFalse(fix(off = true))
        assertFalse(fix(off = false))
        assertFalse(fix(off = false))
    }

    @Test
    fun threeFixesInARowOffTheRouteReroute() {
        gate.startSession()
        assertFalse(fix(off = false))
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertTrue(fix(off = true))
    }

    @Test
    fun aFixBackOnTheRouteStartsTheCountAgain() {
        gate.startSession()
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertFalse(fix(off = false))
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertTrue(fix(off = true))
    }

    @Test
    fun twoFixesInARowLongApartReroute() {
        // A sparse GPS (or positions bridged through a tunnel): two fixes 4 s apart are 3 s off the route.
        gate.startSession()
        assertFalse(fix(off = true, step = 4_000L))
        assertTrue(fix(off = true, step = 4_000L))
    }

    @Test
    fun onFootTwoSecondFixesNeedThree() {
        gate.startSession()
        assertFalse(fix(off = true, step = 2_000L))
        assertFalse(fix(off = true, step = 2_000L))
        assertTrue(fix(off = true, step = 2_000L))
    }

    @Test
    fun aFewFixesOffTheStepButOnTheRouteDoNotReroute() {
        // GPS noise near a later stretch of the route: up to four fixes, then back on the step.
        gate.startSession()
        repeat(4) { assertFalse(fix(off = true, completely = false)) }
        assertFalse(fix(off = false))
        repeat(4) { assertFalse(fix(off = true, completely = false)) }
        assertFalse(fix(off = false))
    }

    @Test
    fun fiveQuickFixesOffTheStepAreNotEnoughTime() {
        // Five positions in a row, but only 2 s of them: not yet stuck.
        gate.startSession()
        repeat(5) { assertFalse(fix(off = true, step = 500L, completely = false)) }
        assertFalse(fix(off = false, step = 500L))
        repeat(5) { assertFalse(fix(off = true, step = 500L, completely = false)) }
    }

    @Test
    fun aTurnDrivenThroughATunnelExitRecovers() {
        // Good fixes up to the tunnel, then positions bridged through it (40 m accuracy: Ferrostar finds no
        // deviation in them, so the handler is not asked), the exit ramp turned without a good fix near the
        // turn: Ferrostar stays on the passed step, and every good fix after it is off that step but on the
        // route. Five such fixes over 5 s ask for a new route from where the car is.
        gate.startSession()
        repeat(20) { assertFalse(fix(off = false)) }
        repeat(15) { assertFalse(fix(off = false)) }
        repeat(5) { assertFalse(fix(off = true, completely = false)) }
        assertTrue(fix(off = true, completely = false))
    }

    @Test
    fun onFootFiveFixesOffTheStepReroute() {
        // A fix every 2 s: the fifth is 8 s after the first.
        gate.startSession()
        repeat(4) { assertFalse(fix(off = true, step = 2_000L, completely = false)) }
        assertTrue(fix(off = true, step = 2_000L, completely = false))
    }

    @Test
    fun offTheStepAndOffTheRouteInTurnsCountTogether() {
        // Never three in a row off the route entirely, but off one way or the other for 5 s.
        gate.startSession()
        assertFalse(fix(off = true, completely = false))
        assertFalse(fix(off = true, completely = false))
        assertFalse(fix(off = true, completely = true, step = 500L))
        assertFalse(fix(off = true, completely = false, step = 1_500L))
        assertFalse(fix(off = true, completely = false))
        assertTrue(fix(off = true, completely = false))
    }

    @Test
    fun afterAnOffTheStepRerouteTheCountStartsAgain() {
        gate.startSession()
        repeat(5) { fix(off = true, completely = false) }
        assertTrue(fix(off = true, completely = false))
        repeat(5) { assertFalse(fix(off = true, completely = false)) }
        assertTrue(fix(off = true, completely = false))
    }

    @Test
    fun thePreviousTripsLastPositionOffTheStepNeverCounts() {
        gate.onFix()
        gate.startSession()
        assertFalse(gate.shouldReroute(false))
        repeat(5) { assertFalse(fix(off = true, completely = false)) }
        assertTrue(fix(off = true, completely = false))
    }

    @Test
    fun thePreviousTripsLastPositionNeverReroutes() {
        // Ferrostar checks the position it saw last (where the previous trip ended) as the session starts,
        // before the first fix of the new trip: never a reroute, and it does not count towards one.
        gate.onFix()
        gate.onFix()
        gate.startSession()
        assertFalse(gate.shouldReroute(true))
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertTrue(fix(off = true))
    }

    @Test
    fun afterARerouteTheCountStartsAgain() {
        gate.startSession()
        fix(off = true)
        fix(off = true)
        assertTrue(fix(off = true))
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertTrue(fix(off = true))
    }

    @Test
    fun aNewSessionForgetsTheCount() {
        gate.startSession()
        fix(off = true)
        fix(off = true)
        gate.startSession()
        assertFalse(fix(off = true))
        assertFalse(fix(off = true))
        assertTrue(fix(off = true))
    }
}
