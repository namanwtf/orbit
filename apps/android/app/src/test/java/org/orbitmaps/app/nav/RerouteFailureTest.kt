package org.orbitmaps.app.nav

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.routing.OfflineRoutingException
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.time.Instant

/**
 * A reroute that finds no route (outside the downloaded regions with no online server): Ferrostar
 * only logs it, so the provider reports it, and the turn card says so instead of an endless
 * "Rerouting…" (nav/TripStopsProvider, nav/RerouteStatus).
 */
class RerouteFailureTest {
    private val here = GeographicCoordinate(28.63, 77.22)
    private val start = UserLocation(here, 5.0, null, Instant.ofEpochMilli(0), null)
    private val waypoints = listOf(Waypoint(GeographicCoordinate(28.57, 77.32), WaypointKind.BREAK))
    private val route = Route(listOf(here, here), BoundingBox(here, here), 0.0, emptyList(), emptyList())

    private class Inner(private val answer: () -> List<Route>) : CustomRouteProvider {
        var calls = 0
        override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> {
            calls++
            return answer()
        }
    }

    private val reported = ArrayList<Throwable?>()

    @Test
    fun aFailedRerouteIsReportedAndStillThrown() = runBlocking {
        val error = OfflineRoutingException("No downloaded region covers this route.")
        val inner = Inner { throw error }
        val provider = TripStopsProvider(inner, trip = { emptyList() }, explicit = { false }, onReroute = { reported += it })
        try {
            provider.getRoutes(start, waypoints)
            fail("expected the error to reach Ferrostar")
        } catch (e: OfflineRoutingException) {
            assertSame(error, e)
        }
        assertEquals(listOf<Throwable?>(error), reported)
    }

    @Test
    fun aRerouteWithNoRouteIsAFailure() = runBlocking {
        val provider = TripStopsProvider(Inner { emptyList() }, trip = { emptyList() }, explicit = { false }, onReroute = { reported += it })
        assertTrue(provider.getRoutes(start, waypoints).isEmpty())
        assertSame(TripStopsProvider.NoRouteFound, reported.single())
    }

    @Test
    fun aRerouteThatWorksClearsTheFailure() = runBlocking {
        val provider = TripStopsProvider(Inner { listOf(route) }, trip = { emptyList() }, explicit = { false }, onReroute = { reported += it })
        assertEquals(listOf(route), provider.getRoutes(start, waypoints))
        assertEquals(1, reported.size)
        assertNull(reported.single())
    }

    @Test
    fun theAppsOwnRequestsAreNotReroutes() = runBlocking {
        // "Directions" reports its own errors in the route sheet.
        val provider = TripStopsProvider(Inner { throw OfflineRoutingException("x") }, trip = { emptyList() }, explicit = { true }, onReroute = { reported += it })
        try {
            provider.getRoutes(start, waypoints)
            fail("expected the error")
        } catch (_: OfflineRoutingException) {
        }
        assertTrue(reported.isEmpty())
    }

    @Test
    fun theTurnCardSaysWhenNoNewRouteIsFound() {
        assertEquals("Rerouting…", RerouteStatus.line(failed = false))
        assertEquals("Can't find a new route here", RerouteStatus.line(failed = true))
    }

    private fun trip(deviation: RouteDeviation) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = start,
        snappedUserLocation = start,
        remainingSteps = emptyList(),
        remainingWaypoints = emptyList(),
        progress = TripProgress(0.0, 0.0, 0.0, 0.0),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = deviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    @Test
    fun backOnTheRouteTheFailureNoLongerApplies() {
        assertTrue(RerouteStatus.backOnRoute(trip(RouteDeviation.NoDeviation)))
        assertFalse(RerouteStatus.backOnRoute(trip(RouteDeviation.Deviation(DeviationKind.CompletelyOffRoute(120.0)))))
        assertFalse(RerouteStatus.backOnRoute(trip(RouteDeviation.Deviation(DeviationKind.OffStepOnRoute(80.0)))))
        assertFalse(RerouteStatus.backOnRoute(TripState.Idle(null)))
    }
}
