package org.orbitmaps.app.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.CONNAUGHT_PLACE
import org.orbitmaps.app.routing.RoutingFixtures.DELHI_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.SCHIPHOL
import org.orbitmaps.app.routing.RoutingFixtures.region
import uniffi.ferrostar.BoundingBox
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

class OfflineRouteProviderTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-provider").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun location(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)

    private fun waypoint(p: LngLat) = Waypoint(GeographicCoordinate(p.lat, p.lon), WaypointKind.BREAK)

    private fun route(distance: Double) = Route(
        geometry = listOf(GeographicCoordinate(CENTRAAL.lat, CENTRAAL.lon), GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon)),
        bbox = BoundingBox(GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon), GeographicCoordinate(CENTRAAL.lat, CENTRAAL.lon)),
        distance = distance,
        waypoints = emptyList(),
        steps = emptyList(),
    )

    /**
     * Stands in for Ferrostar's Valhalla adapter (Rust, not loadable on the JVM): builds the
     * same request JSON and "parses" by counting the OSRM routes.
     */
    private class FakeAdapter(val options: String) : RouteAdapterInterface {
        var parsed: String? = null
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val from = LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)
            val to = waypoints.single().coordinate.let { LngLat(it.lng, it.lat) }
            val body = RoutingFixtures.ferrostarValhallaBody(from, to, JSONObject(options))
            return RouteRequest.HttpPost(OfflineRouteProvider.PLACEHOLDER_ENDPOINT, mapOf("Content-Type" to "application/json"), body.toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> {
            val json = String(response)
            parsed = json
            val routes = JSONObject(json).getJSONArray("routes")
            return (0 until routes.length()).map { i ->
                Route(emptyList(), BoundingBox(GeographicCoordinate(0.0, 0.0), GeographicCoordinate(0.0, 0.0)), routes.getJSONObject(i).getDouble("distance"), emptyList(), emptyList())
            }
        }
    }

    private class RecordingEngine(val response: String) : RouteEngine {
        val requests = mutableListOf<String>()
        override fun route(requestJson: String): String = response.also { requests += requestJson }
        override fun close() {}
    }

    private val osrm = """{"code":"Ok","routes":[{"distance":18234.5},{"distance":19810.0},{"distance":21002.1}],"waypoints":[]}"""

    @Test
    fun routesThroughTheEngineWithTheOnlineRequestBody() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val engine = RecordingEngine(osrm)
        val options = NavigationEngine.routeOptions(UnitSystem.METRIC)
        val adapter = FakeAdapter(options)
        val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(delhi, ams) }, adapter, Dispatchers.Unconfined)

        val routes = provider.getRoutes(location(CENTRAAL), listOf(waypoint(SCHIPHOL)))

        assertEquals(listOf(18234.5, 19810.0, 21002.1), routes.map { it.distance })
        val sent = JSONObject(engine.requests.single())
        assertEquals("osrm", sent.getString("format"))
        assertEquals("auto", sent.getString("costing"))
        assertTrue(sent.getBoolean("banner_instructions"))
        assertTrue(sent.getBoolean("voice_instructions"))
        assertEquals(2, sent.getInt("alternates"))
        assertEquals("kilometers", sent.getString("units"))
        assertEquals(2, sent.getJSONArray("locations").length())
        assertEquals(osrm, adapter.parsed)
    }

    @Test
    fun noCoveringPackMeansNoEngineCall() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val engine = RecordingEngine(osrm)
        val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(ams) }, FakeAdapter("{}"), Dispatchers.Unconfined)
        try {
            provider.getRoutes(location(CENTRAAL), listOf(waypoint(CONNAUGHT_PLACE)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message!!.contains("Offline regions"))
        }
        assertTrue(engine.requests.isEmpty())
    }

    @Test
    fun anEmptyAnswerIsAnError() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val provider = OfflineRouteProvider(
            OfflineRouter({ RecordingEngine("""{"code":"Ok","routes":[]}""") }),
            { listOf(ams) },
            FakeAdapter("{}"),
            Dispatchers.Unconfined,
        )
        try {
            provider.getRoutes(location(CENTRAAL), listOf(waypoint(SCHIPHOL)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message!!.startsWith("No route found"))
        }
    }

    @Test
    fun engineErrorsReachTheCaller() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val failing = object : RouteEngine {
            override fun route(requestJson: String): String = throw OfflineRoutingException.fromEngine("ValhallaError(code=171, No suitable edges near location)")
            override fun close() {}
        }
        val provider = OfflineRouteProvider(OfflineRouter({ failing }), { listOf(ams) }, FakeAdapter("{}"), Dispatchers.Unconfined)
        try {
            provider.getRoutes(location(CENTRAAL), listOf(waypoint(SCHIPHOL)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertEquals(171, e.code)
        }
    }

    @Test
    fun aRerouteJustOutsideTheBoxUsesTheRegion() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val engine = RecordingEngine(osrm)
        val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(ams) }, FakeAdapter("{}"), Dispatchers.Unconfined)
        // 1 km west of the box, back to Schiphol.
        val routes = provider.getRoutes(location(LngLat(4.6853, 52.35)), listOf(waypoint(SCHIPHOL)))
        assertEquals(3, routes.size)
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun aTripBetweenRegionsTriesTheDestinationsAndExplainsAFailure() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX, name = "Amsterdam")
        val delhi = region(root, "delhi-ncr", DELHI_BBOX, name = "Delhi NCR")
        val opened = mutableListOf<String>()
        val noRoadAtStart = object : RouteEngine {
            override fun route(requestJson: String): String = throw OfflineRoutingException.fromEngine("ValhallaError(code=171, No suitable edges near location)")
            override fun close() {}
        }
        val router = OfflineRouter({ config -> opened += config.parentFile!!.name; noRoadAtStart })
        val provider = OfflineRouteProvider(router, { listOf(ams, delhi) }, FakeAdapter("{}"), Dispatchers.Unconfined)
        try {
            provider.getRoutes(location(CENTRAAL), listOf(waypoint(CONNAUGHT_PLACE)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertEquals(171, e.code)
            assertTrue(e.message, e.message!!.contains("outside Delhi NCR"))
            assertTrue(e.message, e.message!!.contains("Offline regions"))
        }
        assertEquals(listOf("delhi-ncr"), opened) // the destination's region was tried
    }

    @Test
    fun requestBodyIsThePostBody() {
        val body = """{"format":"osrm"}"""
        assertEquals(body, OfflineRouteProvider.requestBody(RouteRequest.HttpPost("u", emptyMap(), body.toByteArray())))
        try {
            OfflineRouteProvider.requestBody(RouteRequest.HttpGet("http://x/route?json=", emptyMap()))
            fail("expected an error")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun theMirroredBodyMatchesFerrostar() {
        // Captured from Ferrostar 0.59.0's Rust adapter (RouteAdapter::from_well_known_route_provider,
        // Valhalla, options {"alternates":2,"units":"kilometers","language":"en-US"}) on the host.
        val ferrostar = JSONObject(
            """{"alternates":2,"banner_instructions":true,"costing":"auto","filters":{"action":"include","attributes":["shape_attributes.speed","shape_attributes.speed_limit","shape_attributes.time","shape_attributes.length"]},"format":"osrm","language":"en-US","locations":[{"lat":52.3791,"lon":4.9003,"street_side_tolerance":10},{"lat":52.3094,"lon":4.7621,"type":"break"}],"units":"kilometers","voice_instructions":true}""",
        )
        val mirror = JSONObject(RoutingFixtures.ferrostarValhallaBody(CENTRAAL, SCHIPHOL, JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC))))
        assertEquals(canonical(ferrostar), canonical(mirror))
    }

    /** Key-order independent text of a JSON value (Android's org.json has no `similar`). */
    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":" + canonical(v.get(it)) }
        is org.json.JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.get(it)) }
        is Number -> v.toDouble().toString()
        is String -> "\"$v\""
        else -> v.toString()
    }
}
