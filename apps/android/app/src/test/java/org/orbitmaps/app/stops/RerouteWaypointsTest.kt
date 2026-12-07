package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RerouteWaypointsTest {
    private val b = LngLat(4.2, 52.0)
    private val c = LngLat(4.3, 52.0)
    private val dest = LngLat(4.5, 52.0)

    @Test
    fun aRerouteGoesThroughTheStopsStillAhead() {
        // Ferrostar still lists the stop already passed (4.1); the trip knows only b and c are left.
        val asked = listOf(LngLat(4.1, 52.0), b, c, dest)
        assertEquals(listOf(b, c, dest), RerouteWaypoints.choose(asked, listOf(b, c, dest), explicit = false))
    }

    @Test
    fun theAppsOwnRequestsKeepTheirWaypoints() {
        val asked = listOf(b, dest)
        assertSame(asked, RerouteWaypoints.choose(asked, listOf(c, dest), explicit = true))
    }

    @Test
    fun aTripWithoutStopsLeavesRerouteAlone() {
        val asked = listOf(dest)
        assertSame(asked, RerouteWaypoints.choose(asked, emptyList(), explicit = false))
        assertSame(asked, RerouteWaypoints.choose(asked, listOf(dest), explicit = false))
    }

    @Test
    fun aTripListForAnotherDestinationIsOutOfDate() {
        val asked = listOf(LngLat(5.0, 52.0))
        assertSame(asked, RerouteWaypoints.choose(asked, listOf(b, dest), explicit = false))
    }

    @Test
    fun aWalkToAStationEntranceKeepsTheEntranceOnAReroute() {
        val station = LngLat(4.5, 52.0)
        val entrance = LngLat(4.5004, 52.0002)
        val trip = RerouteWaypoints.trip(listOf(b), station, entrance)
        assertEquals(listOf(b, entrance), trip)
        // Ferrostar reroutes towards the entrance the route was asked for: the entrance stays.
        assertEquals(listOf(b, entrance), RerouteWaypoints.choose(listOf(LngLat(4.1, 52.0), b, entrance), trip, explicit = false))
        // Without an entrance the destination ends the list, as before; without stops there is no list.
        assertEquals(listOf(b, c, dest), RerouteWaypoints.trip(listOf(b, c), dest, null))
        assertEquals(emptyList<LngLat>(), RerouteWaypoints.trip(emptyList(), dest, entrance))
        assertEquals(emptyList<LngLat>(), RerouteWaypoints.trip(listOf(b), null, null))
    }
}
