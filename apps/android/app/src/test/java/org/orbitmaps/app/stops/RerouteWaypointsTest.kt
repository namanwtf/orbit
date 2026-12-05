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
}
