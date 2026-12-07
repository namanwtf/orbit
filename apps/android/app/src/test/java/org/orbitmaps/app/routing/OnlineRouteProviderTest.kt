package org.orbitmaps.app.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.nav.TripStopsProvider
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.time.Instant

class OnlineRouteProviderTest {
    /** Builds a Valhalla-style body with the engine's options; parses `{"routes":[{"coords":[[lon,lat],…]}]}`. */
    private class FakeAdapter : RouteAdapterInterface {
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val body = JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC))
            val locations = JSONArray().put(JSONObject().put("lat", userLocation.coordinates.lat).put("lon", userLocation.coordinates.lng))
            for (w in waypoints) locations.put(JSONObject().put("lat", w.coordinate.lat).put("lon", w.coordinate.lng))
            body.put("locations", locations).put("costing", "auto")
            return RouteRequest.HttpPost(OfflineRouteProvider.PLACEHOLDER_ENDPOINT, mapOf("Content-Type" to "application/json"), body.toString().toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> {
            val routes = JSONObject(String(response)).getJSONArray("routes")
            return (0 until routes.length()).map { i ->
                val c = routes.getJSONObject(i).getJSONArray("coords")
                CrossFixtures.route((0 until c.length()).map { LngLat(c.getJSONArray(it).getDouble(0), c.getJSONArray(it).getDouble(1)) })
            }
        }
    }

    /** Answers with a straight route through the asked locations, and keeps the requests. */
    private class FakeServer : RouteServer {
        val requests = mutableListOf<JSONObject>()
        override suspend fun route(requestJson: String): String {
            val json = JSONObject(requestJson).also { requests += it }
            val locs = json.getJSONArray("locations")
            val coords = JSONArray()
            for (i in 0 until locs.length()) coords.put(JSONArray().put(locs.getJSONObject(i).getDouble("lon")).put(locs.getJSONObject(i).getDouble("lat")))
            return JSONObject().put("routes", JSONArray().put(JSONObject().put("coords", coords))).toString()
        }
    }

    private val start = UserLocation(GeographicCoordinate(28.63, 77.21), 5.0, null, Instant.now(), null)
    private fun wp(p: LngLat) = Waypoint(GeographicCoordinate(p.lat, p.lon), WaypointKind.BREAK)

    private val stopA = LngLat(77.25, 28.60)
    private val stopB = LngLat(77.30, 28.58)
    private val destination = LngLat(77.32, 28.57)

    @Test
    fun aRouteTheAppAsksForKeepsItsAlternates() = runBlocking {
        val server = FakeServer()
        val provider = OnlineRouteProvider(FakeAdapter(), server, isReroute = { false }, dispatcher = Dispatchers.Unconfined)
        val routes = provider.getRoutes(start, listOf(wp(destination)))
        assertEquals(1, routes.size)
        assertEquals(2, server.requests.single().getInt("alternates"))
    }

    @Test
    fun aRerouteAsksForOneRouteOnly() = runBlocking {
        val server = FakeServer()
        val provider = OnlineRouteProvider(FakeAdapter(), server, isReroute = { true }, dispatcher = Dispatchers.Unconfined)
        provider.getRoutes(start, listOf(wp(destination)))
        val body = server.requests.single()
        assertEquals(0, body.getInt("alternates"))
        // Everything else as the adapter built it.
        assertEquals("auto", body.getString("costing"))
        assertEquals("en-US", body.getString("language"))
    }

    @Test
    fun anOnlineRerouteGoesThroughTheStopsStillAhead() = runBlocking {
        // Ferrostar's own reroute asks for its remaining waypoints (stop A was already reached);
        // the trip's list (stop B, then the destination) is what the server gets, as on device.
        val server = FakeServer()
        val online = OnlineRouteProvider(FakeAdapter(), server, isReroute = { true }, dispatcher = Dispatchers.Unconfined)
        val provider = TripStopsProvider(online, trip = { listOf(stopB, destination) }, explicit = { false })
        provider.getRoutes(start, listOf(wp(stopA), wp(stopB), wp(destination)))
        val locs = server.requests.single().getJSONArray("locations")
        assertEquals(3, locs.length())
        assertEquals(stopB.lon, locs.getJSONObject(1).getDouble("lon"), 1e-9)
        assertEquals(destination.lon, locs.getJSONObject(2).getDouble("lon"), 1e-9)
    }

    @Test
    fun noRouteInTheAnswerIsAnOnlineError() = runBlocking {
        val provider = OnlineRouteProvider(FakeAdapter(), { """{"routes":[]}""" }, dispatcher = Dispatchers.Unconfined)
        try {
            provider.getRoutes(start, listOf(wp(destination)))
            fail("expected an error")
        } catch (e: OnlineRoutingException) {
            assertEquals(RouteErrorText.NO_ROUTE, RouteErrorText.of(e))
        }
    }

    @Test
    fun rerouteBodiesDropTheAlternatesOnly() {
        val body = JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)).put("costing", "auto").toString()
        assertSame(body, RerouteRequest.body(body, reroute = false))
        val reroute = JSONObject(RerouteRequest.body(body, reroute = true))
        assertEquals(0, reroute.getInt("alternates"))
        assertEquals("kilometers", reroute.getString("units"))
        assertTrue(reroute.has("costing"))
    }

    @Test
    fun theTravelModeAndRouteOptionsGoOnline() = runBlocking {
        val server = FakeServer()
        val choice = TravelChoice(TravelMode.TWO_WHEELER)
        val provider = OnlineRouteProvider(FakeAdapter(), server, isReroute = { false }, dispatcher = Dispatchers.Unconfined, travel = { choice })
        provider.getRoutes(start, listOf(wp(destination)))
        val sent = server.requests.single()
        val expected = JSONObject(TravelCosting.applyTo(JSONObject().put("costing", "auto").toString(), choice))
        assertEquals(expected.getString("costing"), sent.getString("costing"))
        assertEquals(expected.getJSONObject("costing_options").toString(), sent.getJSONObject("costing_options").toString())
    }
}
