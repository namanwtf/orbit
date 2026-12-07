package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.stops.LegEnd.Arrived
import org.orbitmaps.app.stops.LegEnd.AtStop

/** Ferrostar's Complete on a trip with stops: a stop's leg or the arrival (trips QA M1, M3). */
class LegEndTest {
    // Along a street running east: about 68 m per 0.001 degree of longitude at this latitude.
    private fun at(eastM: Double) = LngLat(4.9 + eastM / 68_000.0, 52.37)

    private val home = at(2_000.0)

    @Test
    fun aLastStopCloseToTheDestinationIsAStopNotTheArrival() {
        // The school 200 m before home: Ferrostar completes the leg 25 m before it, 225 m from home.
        val school = at(1_800.0)
        assertEquals(AtStop(reachedNow = true), LegEnd.of(at(1_775.0), 225.0, school, null, home))
    }

    @Test
    fun aMissingDistanceIsNotTheArrival() {
        val stop = at(1_000.0)
        // No HUD yet, no position: stops remain, so this is the end of a leg.
        assertEquals(AtStop(reachedNow = true), LegEnd.of(null, null, stop, null, home))
        // With a position, the place it completed at decides.
        assertEquals(AtStop(reachedNow = true), LegEnd.of(at(990.0), null, stop, null, home))
        // Without one, little left on the route is still the arrival, as before.
        assertEquals(Arrived, LegEnd.of(null, 120.0, stop, null, home))
    }

    @Test
    fun theDestinationReachedWithAStopMissedIsTheArrival() {
        // The stop was 1 km back and never counted: the trip does not turn round.
        assertEquals(Arrived, LegEnd.of(at(1_990.0), 10.0, at(1_000.0), null, home))
    }

    @Test
    fun aStopCountedJustBeforeFerrostarCompletesItsLegIsNotCountedTwice() {
        // Stop 1 was reached within the arrival radius (40 m); Ferrostar completes at 25 m from it.
        val stop1 = at(500.0)
        val stop2 = at(1_200.0)
        assertEquals(AtStop(reachedNow = false), LegEnd.of(at(475.0), 1_525.0, stop2, stop1, home))
        // A trip with one stop, already counted: it still goes on to the destination.
        assertEquals(AtStop(reachedNow = false), LegEnd.of(at(1_790.0), 210.0, null, at(1_800.0), home))
        // The real arrival later on, with the stop reached long before.
        assertEquals(Arrived, LegEnd.of(at(1_995.0), 5.0, null, stop1, home))
    }

    @Test
    fun aTripWithoutStopsArrives() {
        assertEquals(Arrived, LegEnd.of(at(1_000.0), 1_000.0, null, null, home))
        assertEquals(Arrived, LegEnd.of(null, null, null, null, home))
        assertEquals(Arrived, LegEnd.of(null, null, null, at(100.0), home))
    }

    @Test
    fun aTripWithoutItsScreenGoesOnThroughTheStopsAhead() {
        val a = at(600.0)
        val b = at(1_800.0)
        // Completed at stop a: on through b to home.
        assertEquals(listOf(b, home), LegEnd.onward(listOf(a, b, home), at(580.0)))
        // Completed at b, the last stop, 200 m before home: on to home.
        assertEquals(listOf(home), LegEnd.onward(listOf(b, home), at(1_780.0)))
        // Completed at home: the arrival.
        assertNull(LegEnd.onward(listOf(b, home), at(1_995.0)))
        // No stops on the trip (the engine keeps none): the arrival.
        assertNull(LegEnd.onward(emptyList(), at(1_995.0)))
        assertNull(LegEnd.onward(listOf(home), at(1_995.0)))
    }

    @Test
    fun theStopReachedIsRemembered() {
        val trip = TripStops(remaining = listOf(org.orbitmaps.app.Place("School", null, at(1_800.0))))
        assertEquals(at(1_800.0), trip.reached(0L).lastReached)
        assertNull(trip.lastReached)
    }
}
