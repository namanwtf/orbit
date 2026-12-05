package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat

class TripStopsTest {
    private fun place(name: String) = Place(name, null, LngLat(4.0, 52.0))

    private val trip = TripStops(remaining = listOf(place("Cafe"), place("Bakery"), place("Pharmacy")))

    // 3 stops then the destination: legs end at 2, 5, 7 and 10 km.
    private val legs = RouteLegs(listOf(2_000.0, 5_000.0, 7_000.0, 10_000.0), listOf(200.0, 500.0, 700.0, 1_000.0))

    @Test
    fun reachingAStopMovesItAndStartsTheArrivalMoment() {
        val after = trip.reached(1_000L)
        assertEquals(listOf("Bakery", "Pharmacy"), after.remaining.map { it.name })
        assertEquals(1, after.done)
        assertEquals(3, after.total)
        assertEquals(2, after.nextNumber)
        val a = after.arrival!!
        assertEquals(1, a.number)
        assertEquals(3, a.total)
        assertEquals("Arrived at stop 1 of 3", a.title)
        assertEquals("You have reached your stop, Cafe", a.spoken)
        assertEquals("Cafe", a.name)
    }

    @Test
    fun reachingNothingChangesNothing() {
        val none = TripStops()
        assertSame(none, none.reached(0L))
        assertEquals(0, none.total)
        assertNull(none.next)
    }

    @Test
    fun theNextLegFollowsTheRouteItWasComputedFor() {
        assertEquals(0, trip.nextLeg)
        val one = trip.reached(0L)
        assertEquals(1, one.nextLeg)
        // A reroute: the new route's first leg is the next stop's.
        val rebased = one.rebased()
        assertEquals(0, rebased.nextLeg)
        assertEquals(rebased, rebased.rebased())
        assertEquals(1, rebased.reached(0L).nextLeg)
    }

    @Test
    fun legAdvanceDecidesByDistanceToTheLegEnd() {
        assertFalse(LegAdvance.reachedNext(trip, legs, travelledM = 1_000.0, radiusM = 40.0))
        assertFalse(LegAdvance.reachedNext(trip, legs, travelledM = 1_950.0, radiusM = 40.0))
        assertTrue(LegAdvance.reachedNext(trip, legs, travelledM = 1_960.0, radiusM = 40.0))
        // Past the end of the leg counts too (the car overshot the stop's snap point).
        assertTrue(LegAdvance.reachedNext(trip, legs, travelledM = 2_500.0, radiusM = 40.0))
    }

    @Test
    fun legAdvanceUsesTheNextStopsLegAfterOneIsReached() {
        val one = trip.reached(0L)
        assertFalse(LegAdvance.reachedNext(one, legs, travelledM = 2_500.0, radiusM = 40.0))
        assertTrue(LegAdvance.reachedNext(one, legs, travelledM = 4_970.0, radiusM = 40.0))
    }

    @Test
    fun theDestinationIsNeverAStopArrival() {
        val last = TripStops(remaining = listOf(place("Only")), done = 2, legBase = 0)
        // Four legs: index 2 is a stop's, index 3 the destination's.
        assertTrue(LegAdvance.reachedNext(last, legs, travelledM = 7_000.0, radiusM = 40.0))
        val beyond = TripStops(remaining = listOf(place("Odd")), done = 3, legBase = 0)
        assertFalse(LegAdvance.reachedNext(beyond, legs, travelledM = 10_000.0, radiusM = 40.0))
    }

    @Test
    fun legAdvanceNeedsStopsAndKnownLegs() {
        assertFalse(LegAdvance.reachedNext(TripStops(), legs, 9_999.0, 40.0))
        assertFalse(LegAdvance.reachedNext(trip, null, 9_999.0, 40.0))
        assertFalse(LegAdvance.reachedNext(trip, RouteLegs(listOf(5_000.0), listOf(500.0)), 9_999.0, 40.0))
    }

    @Test
    fun theArrivalMomentStaysWhileStandingAndEndsAfterDrivingOff() {
        val a = StopArrival(1, 3, "Cafe", atMs = 0L)
        // Standing still: stays, however long.
        assertSame(a, a.update(60_000L, 0.0))
        // Driving off: starts the count, ends after the drive-off time (and not before it was readable).
        val moving = a.update(10_000L, 8.0)!!
        assertEquals(10_000L, moving.movingSinceMs)
        assertNotNull(moving.update(13_000L, 8.0))
        assertNull(moving.update(14_000L, 8.0))
    }

    @Test
    fun stoppingAgainRestartsTheDriveOffCount() {
        val a = StopArrival(1, 3, "Cafe", atMs = 0L)
        val moving = a.update(10_000L, 8.0)!!
        val stopped = moving.update(12_000L, 0.5)!!
        assertNull(stopped.movingSinceMs)
        assertEquals(12_500L, stopped.update(12_500L, 8.0)!!.movingSinceMs)
    }

    @Test
    fun theArrivalMomentIsNeverGoneBeforeItCanBeRead() {
        val a = StopArrival(1, 3, "Cafe", atMs = 0L, movingSinceMs = -5_000L)
        assertNotNull(a.update(1_000L, 8.0))
        assertNull(a.update(StopArrival.MIN_SHOWN_MS + 1, 8.0))
    }

    @Test
    fun continuingClearsTheMoment() {
        val after = trip.reached(5L)
        assertNotNull(after.arrival)
        assertNull(after.continued().arrival)
        assertSame(trip, trip.continued())
    }
}
