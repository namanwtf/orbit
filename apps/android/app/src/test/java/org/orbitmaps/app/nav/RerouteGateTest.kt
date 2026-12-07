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
    fun offTheStepButOnTheRouteNeverReroutes() {
        gate.startSession()
        repeat(10) { assertFalse(fix(off = true, completely = false)) }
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
