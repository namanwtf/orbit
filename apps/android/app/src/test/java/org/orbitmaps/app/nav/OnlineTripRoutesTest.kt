package org.orbitmaps.app.nav

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.routing.RoutingMode
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.time.Instant

/** A trip routed online moves to the phone the moment online routing is turned off (Private mode, say). */
class OnlineTripRoutesTest {
    private class Counting : CustomRouteProvider {
        var calls = 0
        override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> {
            calls++
            return emptyList()
        }
    }

    private val here = UserLocation(GeographicCoordinate(28.6, 77.2), 5.0, null, Instant.now(), null)
    private val there = listOf(Waypoint(GeographicCoordinate(26.9, 75.8), WaypointKind.BREAK))

    private fun config(mode: RoutingMode, url: String = "https://valhalla.example") = RoutingConfig(url, UnitSystem.METRIC, mode)

    @Test
    fun afterGoingOnDeviceNoRequestReachesTheServer() = runBlocking {
        val server = Counting()
        val phone = Counting()
        var built = 0
        val routes = OnlineTripRoutes(server) { built++; phone }
        routes.getRoutes(here, there)
        assertEquals(1, server.calls)
        // The phone's provider is only built when it is needed.
        assertEquals(0, built)
        routes.goOnDevice()
        assertTrue(routes.onPhone)
        repeat(3) { routes.getRoutes(here, there) }
        assertEquals(1, server.calls)
        assertEquals(3, phone.calls)
        assertEquals(1, built)
    }

    @Test
    fun onlyTurningOnlineRoutingOffMovesARunningTrip() {
        val online = config(RoutingMode.ONLINE)
        // Private mode on (the view model then asks for on device), or Routing set to on device.
        assertTrue(OnlineTripRoutes.mustGoOnDevice(online, config(RoutingMode.ON_DEVICE)))
        // The server cleared while Always online.
        assertTrue(OnlineTripRoutes.mustGoOnDevice(online, config(RoutingMode.ONLINE, url = " ")))
        // Other changes wait for the trip to end, as before.
        assertFalse(OnlineTripRoutes.mustGoOnDevice(online, online.copy(costing = "pedestrian")))
        assertFalse(OnlineTripRoutes.mustGoOnDevice(online, online.copy(valhallaBaseUrl = "https://other.example")))
        assertFalse(OnlineTripRoutes.mustGoOnDevice(config(RoutingMode.ON_DEVICE), online))
        assertFalse(OnlineTripRoutes.mustGoOnDevice(null, config(RoutingMode.ON_DEVICE)))
    }

    private val root: File = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }
    private val engine = File(root, "nav/NavigationEngine.kt").readText()

    @Test
    fun theEngineMovesTheRunningTripBeforeKeepingTheRestForLater() {
        // NavigationEngine needs the phone (Ferrostar's native core); its wiring is read from the source.
        val configure = engine.substring(engine.indexOf("fun configure("), engine.indexOf("private fun buildCore("))
        val navigating = configure.indexOf("is uniffi.ferrostar.TripState.Navigating")
        val move = configure.indexOf("if (OnlineTripRoutes.mustGoOnDevice(config, next)) onlineTrip?.goOnDevice()")
        assertTrue(navigating >= 0 && move > navigating)
        assertTrue(move < configure.indexOf("pending = next"))
        // Always online builds the switchable provider, and the core keeps a handle on it.
        assertTrue(engine.contains("RoutingMode.ONLINE -> OnlineTripRoutes("))
        assertTrue(engine.contains("onlineTrip = routes as? OnlineTripRoutes"))
        // A new trip takes the settings that changed during the last one.
        val start = engine.substring(engine.indexOf("    fun start("))
        assertTrue(start.indexOf("pending?.let {") < start.indexOf("val cfg = config ?: return"))
    }
}
