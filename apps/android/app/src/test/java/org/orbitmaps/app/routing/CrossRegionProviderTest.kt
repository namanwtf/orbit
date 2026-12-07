package org.orbitmaps.app.routing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.routing.RoutingFixtures.featuresWith
import org.orbitmaps.app.routing.RoutingFixtures.region
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.nio.file.Files
import java.time.Instant

/** [OfflineRouteProvider] across regions, with fake engines that have roads only inside a box each. */
class CrossRegionProviderTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-cross-provider").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val delhi = LngLat(77.2167, 28.6315)
    private val jaipur = LngLat(75.7873, 26.9124)
    private val delhiBox = listOf(76.8, 28.3, 77.6, 28.9)
    private val rajasthanBox = listOf(69.5, 23.0, 78.3, 30.2)

    private fun location(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)
    private fun waypoint(p: LngLat) = Waypoint(GeographicCoordinate(p.lat, p.lon), WaypointKind.BREAK)

    /** Builds the body Ferrostar would and "parses" a straight-line answer into a route with steps. */
    private class FakeAdapter(val options: String) : RouteAdapterInterface {
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val from = LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)
            val to = waypoints.single().coordinate.let { LngLat(it.lng, it.lat) }
            val body = RoutingFixtures.ferrostarValhallaBody(from, to, JSONObject(options))
            return RouteRequest.HttpPost(OfflineRouteProvider.PLACEHOLDER_ENDPOINT, mapOf("Content-Type" to "application/json"), body.toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> {
            val routes = JSONObject(String(response)).getJSONArray("routes")
            return (0 until routes.length()).map { i ->
                val c = routes.getJSONObject(i).getJSONArray("coords")
                val pts = (0 until c.length()).map { LngLat(c.getJSONArray(it).getDouble(0), c.getJSONArray(it).getDouble(1)) }
                CrossFixtures.route(pts)
            }
        }
    }

    /** Roads only inside [roads]; a point outside has no road ([strict]) or snaps to the nearest road. */
    private class FakeEngine(val roads: List<Double>, val strict: Boolean = true) : RouteEngine {
        val requests = mutableListOf<JSONObject>()

        private fun snap(lon: Double, lat: Double) = LngLat(lon.coerceIn(roads[0], roads[2]), lat.coerceIn(roads[1], roads[3]))

        override fun route(requestJson: String): String {
            val json = JSONObject(requestJson).also { requests += it }
            val locs = json.getJSONArray("locations")
            val a = locs.getJSONObject(0)
            val b = locs.getJSONObject(locs.length() - 1)
            val from = LngLat(a.getDouble("lon"), a.getDouble("lat"))
            val to = LngLat(b.getDouble("lon"), b.getDouble("lat"))
            val sf = snap(from.lon, from.lat)
            val st = snap(to.lon, to.lat)
            if (strict && (sf != from || st != to)) throw OfflineRoutingException.fromEngine("ValhallaError(code=171, No suitable edges near location)")
            val coords = JSONArray()
            for (i in 0..4) {
                val t = i / 4.0
                coords.put(JSONArray().put(sf.lon + (st.lon - sf.lon) * t).put(sf.lat + (st.lat - sf.lat) * t))
            }
            return JSONObject().put("routes", JSONArray().put(JSONObject().put("coords", coords))).toString()
        }

        override fun close() {}
    }

    private class Setup(val provider: OfflineRouteProvider, val opened: MutableList<String>, val engines: Map<String, FakeEngine>)

    private fun setup(
        installed: List<org.orbitmaps.app.packs.InstalledRegion>,
        engines: Map<String, FakeEngine>,
        withGateways: Boolean = true,
        online: RouteServer? = null,
    ): Setup {
        val opened = mutableListOf<String>()
        val router = OfflineRouter({ config -> config.parentFile!!.name.also { opened += it }.let { engines.getValue(it) } })
        val provider = OfflineRouteProvider(
            router, { installed }, FakeAdapter(NavigationEngine.routeOptions(UnitSystem.METRIC)), Dispatchers.Unconfined,
            online = { online },
            gateways = if (withGateways) GatewayStore() else null,
        )
        return Setup(provider, opened, engines)
    }

    private val gatewaysOfDelhi = featuresWith(listOf(76.82, 28.31, "NH 48", "primary", "both", 225))

    @Test
    fun aTripFromOneRegionIntoAnotherIsRoutedInTwoPartsAndJoined() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, features = gatewaysOfDelhi)
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val s = setup(listOf(delhiR, rajR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "rajasthan" to FakeEngine(listOf(69.5, 23.0, 77.0, 30.2))))

        val routes = s.provider.getRoutes(location(delhi), listOf(waypoint(jaipur)))

        assertEquals(1, routes.size)
        val route = routes.single()
        assertEquals(delhi.lon, route.geometry.first().lng, 1e-9)
        assertEquals(jaipur.lon, route.geometry.last().lng, 1e-9)
        // One guided route: a single arrive banner, at the destination.
        assertEquals(1, route.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE })
        // Rajasthan's box holds both ends but has no road at Delhi: it was tried first, then Delhi's part, then Rajasthan's.
        assertEquals(listOf("rajasthan", "delhi-ncr", "rajasthan"), s.opened)
        // The two parts were asked to meet on the gateway's road, in its direction.
        val delhiBody = s.engines.getValue("delhi-ncr").requests.single()
        assertEquals(225, delhiBody.getJSONArray("locations").getJSONObject(1).getInt("heading"))
        assertEquals(0, delhiBody.getInt("alternates"))
        // Extras (lane data) were remembered for the joined route.
        assertTrue(RouteExtras.of(route) == null || RouteExtras.of(route)!!.steps.size == route.steps.size)
    }

    @Test
    fun aRegionThatOnlySnapsFarAwayDoesNotHideTheTripAcrossRegions() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, features = gatewaysOfDelhi)
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        // Rajasthan snaps Delhi to its nearest road, 21 km west: that is no route from Delhi.
        val s = setup(listOf(delhiR, rajR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "rajasthan" to FakeEngine(listOf(69.5, 23.0, 77.0, 30.2), strict = false)))

        val route = s.provider.getRoutes(location(delhi), listOf(waypoint(jaipur))).single()

        assertEquals(delhi.lon, route.geometry.first().lng, 1e-9)
        assertTrue(s.opened.contains("delhi-ncr"))
    }

    @Test
    fun withoutGatewaysTheUserIsToldToUpdateTheRegions() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, name = "Delhi NCR")
        val rajR = region(root, "rajasthan", rajasthanBox, name = "Rajasthan")
        val s = setup(listOf(delhiR, rajR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "rajasthan" to FakeEngine(listOf(69.5, 23.0, 77.0, 30.2))))
        try {
            s.provider.getRoutes(location(delhi), listOf(waypoint(jaipur)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message, e.message!!.contains("update Delhi NCR, Rajasthan in Offline regions"))
            assertEquals(171, e.code)
        }
    }

    @Test
    fun aMissingMiddleRegionIsNamedAsSomethingToDownload() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, features = gatewaysOfDelhi)
        val gujaratBox = listOf(68.1, 20.1, 74.5, 24.7)
        val gujR = region(root, "gujarat", gujaratBox, features = featuresWith())
        val s = setup(listOf(delhiR, gujR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "gujarat" to FakeEngine(gujaratBox)))
        try {
            s.provider.getRoutes(location(delhi), listOf(waypoint(LngLat(72.5714, 23.0225))))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message, e.message!!.contains("Download the regions between them"))
        }
    }

    @Test
    fun theOnlineServerIsTheLastResortAfterTheRegionsCannotJoin() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox)
        val rajR = region(root, "rajasthan", rajasthanBox)
        val server = object : RouteServer {
            var called = 0
            override suspend fun route(requestJson: String): String {
                called++
                return """{"routes":[{"coords":[[77.2,28.6],[75.8,26.9]]}]}"""
            }
        }
        val s = setup(listOf(delhiR, rajR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "rajasthan" to FakeEngine(listOf(69.5, 23.0, 77.0, 30.2))), online = server)
        val routes = s.provider.getRoutes(location(delhi), listOf(waypoint(jaipur)))
        assertEquals(1, routes.size)
        assertEquals(1, server.called)
    }

    @Test
    fun withoutAGatewayStoreTheOldBehaviourIsKept() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, features = gatewaysOfDelhi, name = "Delhi NCR")
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith(), name = "Rajasthan")
        val s = setup(listOf(delhiR, rajR), mapOf("delhi-ncr" to FakeEngine(delhiBox), "rajasthan" to FakeEngine(listOf(69.5, 23.0, 77.0, 30.2))), withGateways = false)
        try {
            s.provider.getRoutes(location(delhi), listOf(waypoint(jaipur)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertEquals(171, e.code)
        }
        assertEquals(listOf("rajasthan"), s.opened)
    }

    // A Rajasthan pack whose box reaches Delhi but whose roads end at 77.0 E: Valhalla snaps Delhi to a road 21 km west.
    private val westRoads = listOf(69.5, 23.0, 77.0, 30.2)

    @Test
    fun aDestinationFarFromEveryRoadIsAnErrorWithTheDistanceNotAFarAwayArrival() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val s = setup(listOf(rajR), mapOf("rajasthan" to FakeEngine(westRoads, strict = false)))
        try {
            val routes = s.provider.getRoutes(location(jaipur), listOf(waypoint(delhi)))
            fail("expected an error, got a route ending at ${routes.first().geometry.last()}")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message, e.message!!.startsWith("No route: the destination is 21 km from the nearest road in your downloaded regions."))
            // Shown as is in the route sheet.
            assertEquals(e.message, RouteErrorText.of(e))
        }
    }

    @Test
    fun aStartFarFromEveryRoadIsSaidAsTheStartInTheChosenUnits() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val opened = mutableListOf<String>()
        val provider = OfflineRouteProvider(
            OfflineRouter({ config -> config.parentFile!!.name.also { opened += it }.let { FakeEngine(westRoads, strict = false) } }),
            { listOf(rajR) }, FakeAdapter(NavigationEngine.routeOptions(UnitSystem.IMPERIAL)), Dispatchers.Unconfined,
            online = { null }, gateways = GatewayStore(), units = UnitSystem.IMPERIAL,
        )
        try {
            provider.getRoutes(location(delhi), listOf(waypoint(jaipur)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message, e.message!!.startsWith("No route: the start is 13 mi from the nearest road"))
        }
    }

    @Test
    fun aFarSnappedRouteGoesToTheOnlineServerWhenOnlineRoutingIsAllowed() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val server = object : RouteServer {
            var called = 0
            override suspend fun route(requestJson: String): String {
                called++
                return """{"routes":[{"coords":[[75.7873,26.9124],[77.2167,28.6315]]}]}"""
            }
        }
        val s = setup(listOf(rajR), mapOf("rajasthan" to FakeEngine(westRoads, strict = false)), online = server)
        val route = s.provider.getRoutes(location(jaipur), listOf(waypoint(delhi))).single()
        assertEquals(1, server.called)
        assertEquals(delhi.lon, route.geometry.last().lng, 1e-9)
        assertTrue(OnlineRouting.isOnline(route))
    }

    @Test
    fun anOnlineRouteThatAlsoEndsFarAwayIsAnErrorToo() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val server = RouteServer { """{"routes":[{"coords":[[75.7873,26.9124],[77.0,28.6315]]}]}""" }
        val s = setup(listOf(rajR), mapOf("rajasthan" to FakeEngine(westRoads, strict = false)), online = server)
        try {
            s.provider.getRoutes(location(jaipur), listOf(waypoint(delhi)))
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertEquals("No route: the destination is 21 km from the nearest road. Choose a place nearer a road.", e.message)
        }
    }

    @Test
    fun aRouteThatEndsNearItsPointsIsKept() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val s = setup(listOf(rajR), mapOf("rajasthan" to FakeEngine(westRoads, strict = false)))
        val near = LngLat(76.9, 28.0)
        val route = s.provider.getRoutes(location(jaipur), listOf(waypoint(near))).single()
        assertEquals(near.lon, route.geometry.last().lng, 1e-9)
    }

    @Test
    fun aSupersededRequestStopsBeforeItsNextPart() = runBlocking {
        val delhiR = region(root, "delhi-ncr", delhiBox, features = gatewaysOfDelhi)
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        var request: kotlinx.coroutines.Job? = null
        var calls = 0
        fun cancelling(inner: FakeEngine) = object : RouteEngine {
            override fun route(requestJson: String): String {
                calls++
                // A newer request replaced this one while the engine worked on its first part.
                request!!.cancel()
                return inner.route(requestJson)
            }

            override fun close() {}
        }
        val engines = mapOf("delhi-ncr" to cancelling(FakeEngine(delhiBox)), "rajasthan" to cancelling(FakeEngine(westRoads)))
        val router = OfflineRouter({ config -> engines.getValue(config.parentFile!!.name) })
        val provider = OfflineRouteProvider(
            router, { listOf(delhiR, rajR) }, FakeAdapter(NavigationEngine.routeOptions(UnitSystem.METRIC)), Dispatchers.Unconfined,
            online = { null }, gateways = GatewayStore(),
        )
        val deferred = async(Dispatchers.Unconfined, start = CoroutineStart.LAZY) { provider.getRoutes(location(delhi), listOf(waypoint(jaipur))) }
        request = deferred
        try {
            deferred.await()
            fail("expected the request to be cancelled")
        } catch (e: CancellationException) {
            // cancelled
        }
        // Rajasthan's whole-trip try ran; Delhi's and Rajasthan's parts were never asked for.
        assertEquals(1, calls)
    }

    @Test
    fun aTripInsideOneRegionNeverLooksAtGateways() = runBlocking {
        val rajR = region(root, "rajasthan", rajasthanBox, features = featuresWith())
        val s = setup(listOf(rajR), mapOf("rajasthan" to FakeEngine(rajasthanBox)))
        val routes = s.provider.getRoutes(location(LngLat(75.0, 26.0)), listOf(waypoint(jaipur)))
        assertEquals(1, routes.size)
        assertEquals(listOf("rajasthan"), s.opened)
    }
}
