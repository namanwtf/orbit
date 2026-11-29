package org.orbitmaps.app.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.SCHIPHOL
import org.orbitmaps.app.routing.RoutingFixtures.region
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.nio.file.Files
import java.time.Instant

/** The route provider keeps the answer's lane and sign data, and asks the engine for lane counts on device only. */
class RouteLaneExtrasTest {
    private lateinit var root: File
    private val osrm = LaneFixtures.text("amsterdam-schiphol-route.json")
    private val trace = LaneFixtures.text("amsterdam-schiphol-trace.json")

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-lane-extras").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** Builds the request as Ferrostar's adapter would, and "parses" with the mirror of Ferrostar's parser. */
    private class Adapter : RouteAdapterInterface {
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val from = LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)
            val to = waypoints.single().coordinate.let { LngLat(it.lng, it.lat) }
            return RouteRequest.HttpPost("http://x.invalid", emptyMap(), RoutingFixtures.ferrostarValhallaBody(from, to, JSONObject()).toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> = listOf(LaneFixtures.ferrostarRoute(String(response)))
    }

    private inner class Engine : RouteEngine {
        val traces = mutableListOf<String>()
        override fun route(requestJson: String): String = osrm
        override fun traceAttributes(requestJson: String): String = trace.also { traces += requestJson }
        override fun close() {}
    }

    private fun location(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)

    @Test
    fun onDeviceRoutesGetTheirLaneCountsFromOneTraceEach() = runBlocking {
        val engine = Engine()
        val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(region(root, "amsterdam", AMSTERDAM_BBOX)) }, Adapter(), Dispatchers.Unconfined)
        val route = provider.getRoutes(location(CENTRAAL), listOf(Waypoint(GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon), WaypointKind.BREAK))).single()
        val extras = RouteExtras.of(route)
        assertNotNull(extras)
        assertEquals("NL", extras!!.country)
        assertTrue(extras.laneCounts!!.isNotEmpty())
        // One trace per route, over the route's own shape, with the trip's costing.
        val req = JSONObject(engine.traces.single())
        assertEquals(JSONObject(osrm).getJSONArray("routes").getJSONObject(0).getString("geometry"), req.getString("encoded_polyline"))
        assertEquals("auto", req.getString("costing"))
    }

    @Test
    fun noTraceForWalkingNorForTheOnlineFallback() = runBlocking {
        val engine = Engine()
        val walk = OfflineRouteProvider(
            OfflineRouter({ engine }), { listOf(region(root, "amsterdam", AMSTERDAM_BBOX)) }, Adapter(), Dispatchers.Unconfined,
            travel = { TravelChoice(TravelMode.WALK) },
        )
        val r = walk.getRoutes(location(CENTRAAL), listOf(Waypoint(GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon), WaypointKind.BREAK))).single()
        assertTrue(engine.traces.isEmpty())
        assertNull(RouteExtras.of(r)!!.laneCounts)
        // Outside every region: the online server's answer is parsed too, no second request is made.
        var calls = 0
        val online = OfflineRouteProvider(
            OfflineRouter({ engine }), { emptyList() }, Adapter(), Dispatchers.Unconfined,
            online = { RouteServer { calls++; osrm } },
        )
        val o = online.getRoutes(location(CENTRAAL), listOf(Waypoint(GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon), WaypointKind.BREAK))).single()
        assertEquals(1, calls)
        assertTrue(engine.traces.isEmpty())
        assertEquals("A10: Amersfoort, Utrecht", RouteExtras.of(o)!!.steps[3].destinations)
        assertNull(RouteExtras.of(o)!!.laneCounts)
    }
}
