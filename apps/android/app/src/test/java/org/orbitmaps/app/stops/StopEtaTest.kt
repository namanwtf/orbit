package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat

class StopEtaTest {
    private fun place(name: String) = Place(name, null, LngLat(4.0, 52.0))

    // Cafe at 200 s, Bakery at 500 s, destination at 1000 s from the start of the route.
    private val legs = RouteLegs(listOf(2_000.0, 5_000.0, 10_000.0), listOf(200.0, 500.0, 1_000.0))
    private val trip = TripStops(remaining = listOf(place("Cafe"), place("Bakery")))

    @Test
    fun theTimeToALegEndIsWhatIsLeftMinusWhatFollowsIt() {
        // 700 s left of 1000: 300 s driven. Bakery (500) is 200 s away, Cafe (200) is passed (clamped to 0).
        assertEquals(200.0, StopEta.secondsToLegEnd(500.0, 1_000.0, 700.0), 1e-9)
        assertEquals(0.0, StopEta.secondsToLegEnd(200.0, 1_000.0, 700.0), 1e-9)
        assertEquals(700.0, StopEta.secondsToLegEnd(1_000.0, 1_000.0, 700.0), 1e-9)
    }

    @Test
    fun navigatingListsEachStopAndTheDestination() {
        val rows = StopEta.navigating(trip, legs, "Home", remainingS = 900.0)
        assertEquals(3, rows.size)
        assertEquals("Stop 1", rows[0].label)
        assertEquals(100.0, rows[0].seconds, 1e-9)
        assertEquals("Stop 2", rows[1].label)
        assertEquals(400.0, rows[1].seconds, 1e-9)
        assertEquals("Arrive", rows[2].label)
        assertEquals("Home", rows[2].name)
        assertEquals(900.0, rows[2].seconds, 1e-9)
        assertTrue(rows[2].destination)
        assertFalse(rows[0].destination)
    }

    @Test
    fun numbersContinueAfterAStopWasReached() {
        // Cafe reached; the route was not recomputed, so the legs are still the original ones.
        val after = trip.reached(0L)
        val rows = StopEta.navigating(after, legs, "Home", remainingS = 650.0)
        assertEquals(listOf("Stop 2", "Arrive"), rows.map { it.label })
        assertEquals(150.0, rows[0].seconds, 1e-9)
    }

    @Test
    fun noRowsWithoutStopsOrLegs() {
        assertEquals(emptyList<StopEta.Row>(), StopEta.navigating(TripStops(), legs, "Home", 500.0))
        assertEquals(emptyList<StopEta.Row>(), StopEta.navigating(trip, null, "Home", 500.0))
        assertEquals(emptyList<StopEta.Row>(), StopEta.preview(emptyList(), legs, "Home"))
        assertEquals(emptyList<StopEta.Row>(), StopEta.preview(trip.remaining, RouteLegs(listOf(5.0), listOf(5.0)), "Home"))
    }

    @Test
    fun previewTimesRunFromTheStart() {
        val rows = StopEta.preview(trip.remaining, legs, "Home")
        assertEquals(listOf(200.0, 500.0, 1_000.0), rows.map { it.seconds })
        assertEquals(listOf("Stop 1", "Stop 2", "Arrive"), rows.map { it.label })
        assertEquals("Cafe", rows[0].name)
    }

    @Test
    fun theHudLines() {
        val clock: (Double) -> String = { "t+${it.toInt()}" }
        assertEquals("Next stop 1 of 2 · Cafe · t+100", StopHud.nextLine(trip, legs, 900.0, clock))
        val after = trip.reached(0L)
        assertEquals("Next stop 2 of 2 · Bakery · t+150", StopHud.nextLine(after, legs, 650.0, clock))
        assertNull(StopHud.nextLine(TripStops(), legs, 900.0, clock))
        assertEquals(
            listOf("Stop 1 · Cafe · t+100", "Stop 2 · Bakery · t+400", "Arrive · Home · t+900"),
            StopHud.overviewLines(trip, legs, "Home", 900.0, clock),
        )
        assertEquals(listOf("Stop 2 · Bakery · t+150", "Arrive · t+650"), StopHud.overviewLines(after, legs, null, 650.0, clock))
    }
}
