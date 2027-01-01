package org.orbitmaps.app.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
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

/** Request bodies per travel mode: costing, costing options, and the rest of Ferrostar's body untouched. */
class TravelCostingTest {
    private val vondelpark = LngLat(4.8686, 52.3579)

    /** Ferrostar 0.59.0's body for Centraal → Vondelpark with the app's options (the adapter always says "auto" here). */
    private val ferrostar = RoutingFixtures.ferrostarValhallaBody(CENTRAAL, vondelpark, JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)))

    private fun body(choice: TravelChoice) = JSONObject(TravelCosting.applyTo(ferrostar, choice))

    private fun options(choice: TravelChoice): JSONObject? = body(choice).optJSONObject("costing_options")

    @Test
    fun eachModeSendsItsValhallaCosting() {
        val costings = TravelMode.entries.associateWith { body(TravelChoice(it)).getString("costing") }
        assertEquals(
            mapOf(
                TravelMode.DRIVE to "auto",
                // The electric car has no Valhalla profile, so it rides the same `auto` costing as the car.
                TravelMode.EV to "auto",
                TravelMode.TWO_WHEELER to "motor_scooter",
                TravelMode.BIKE to "bicycle",
                TravelMode.WALK to "pedestrian",
            ),
            costings,
        )
    }

    @Test
    fun theRestOfFerrostarsBodyIsKept() {
        val original = JSONObject(ferrostar)
        for (mode in TravelMode.entries) {
            val sent = body(TravelChoice(mode, RouteOption.entries.toSet()))
            for (key in original.keys()) {
                if (key == "costing") continue
                assertEquals("$mode $key", canonical(original.get(key)), canonical(sent.get(key)))
            }
            assertEquals(original.length() + if (sent.has("costing_options")) 1 else 0, sent.length())
        }
    }

    @Test
    fun driveWithoutOptionsIsExactlyFerrostarsBody() {
        assertEquals(canonical(JSONObject(ferrostar)), canonical(body(TravelChoice.DEFAULT)))
        assertFalse(body(TravelChoice(TravelMode.BIKE)).has("costing_options"))
    }

    @Test
    fun twoWheelerAlwaysSendsItsTopSpeed() {
        // Valhalla's motor_scooter default (45 km/h) made every faster road slow; every request,
        // with or without options, sets the two-wheeler's own top speed.
        for (on in listOf(emptySet(), RouteOption.forMode(TravelMode.TWO_WHEELER).toSet())) {
            val scooter = options(TravelChoice(TravelMode.TWO_WHEELER, on))!!.getJSONObject("motor_scooter")
            assertEquals(TravelCosting.TWO_WHEELER_TOP_SPEED_KMH, scooter.getInt("top_speed"))
        }
        assertEquals(listOf("top_speed"), options(TravelChoice(TravelMode.TWO_WHEELER))!!.getJSONObject("motor_scooter").keys().asSequence().toList())
        // Within Valhalla's accepted range for motor_scooter (20 to 120 km/h), above its 45 km/h default.
        assertTrue(TravelCosting.TWO_WHEELER_TOP_SPEED_KMH in 46..120)
        // Never on another mode.
        for (mode in TravelMode.entries - TravelMode.TWO_WHEELER) {
            val o = options(TravelChoice(mode, RouteOption.forMode(mode).toSet()))?.optJSONObject(mode.costing)
            assertFalse(mode.name, o?.has("top_speed") == true)
        }
    }

    @Test
    fun evRidesAutoCostingWithItsEvRelevantOptions() {
        // Default EV is exactly Ferrostar's body on `auto`, no costing options (like the car with none on).
        assertEquals(canonical(JSONObject(ferrostar)), canonical(body(TravelChoice(TravelMode.EV))))
        assertEquals("auto", body(TravelChoice(TravelMode.EV)).getString("costing"))
        val on = options(TravelChoice(TravelMode.EV, setOf(RouteOption.EV_AVOID_HIGHWAYS, RouteOption.EV_AVOID_TOLLS, RouteOption.EV_AVOID_FERRIES)))!!
            .getJSONObject("auto")
        assertEquals(0.1, on.getDouble("use_highways"), 1e-9) // EVs lose range at motorway speed
        assertEquals(0.0, on.getDouble("use_tolls"), 1e-9)
        assertEquals(0.0, on.getDouble("use_ferry"), 1e-9)
        assertEquals(3, on.length())
        assertFalse(on.has("top_speed")) // no energy/battery model in Valhalla's auto
        // The EV options apply to EV only; picked for another mode they are dropped (remembered, not sent).
        assertEquals(null, options(TravelChoice(TravelMode.DRIVE, setOf(RouteOption.EV_AVOID_HIGHWAYS))))
        assertEquals(listOf(RouteOption.EV_AVOID_HIGHWAYS, RouteOption.EV_AVOID_TOLLS, RouteOption.EV_AVOID_FERRIES), RouteOption.forMode(TravelMode.EV))
    }

    @Test
    fun optionsPerMode() {
        val drive = options(TravelChoice(TravelMode.DRIVE, setOf(RouteOption.DRIVE_AVOID_HIGHWAYS, RouteOption.DRIVE_AVOID_TOLLS)))!!.getJSONObject("auto")
        assertEquals(0.1, drive.getDouble("use_highways"), 1e-9)
        assertEquals(0.0, drive.getDouble("use_tolls"), 1e-9)

        val scooter = options(TravelChoice(TravelMode.TWO_WHEELER, setOf(RouteOption.TWO_WHEELER_AVOID_HIGHWAYS)))!!.getJSONObject("motor_scooter")
        assertEquals(0.1, scooter.getDouble("use_primary"), 1e-9)

        val bike = options(TravelChoice(TravelMode.BIKE, setOf(RouteOption.BIKE_QUIET_STREETS)))!!.getJSONObject("bicycle")
        assertEquals(0.1, bike.getDouble("use_roads"), 1e-9)
        assertEquals(1, bike.length())
    }

    @Test
    fun walkingIsShortestOrQuietest() {
        val shortest = options(TravelChoice(TravelMode.WALK))!!.getJSONObject("pedestrian")
        assertTrue(shortest.getBoolean("shortest"))
        assertEquals(1, shortest.length())

        val quiet = options(TravelChoice(TravelMode.WALK, setOf(RouteOption.WALK_QUIETEST)))!!.getJSONObject("pedestrian")
        assertFalse(quiet.has("shortest"))
        assertTrue(quiet.getDouble("walkway_factor") < 1.0) // footways cheaper than Valhalla's default 1.0
        assertTrue(quiet.getDouble("use_living_streets") > 0.6)
    }

    @Test
    fun theShortestChipIsChosenOnlyWhileTheShortestMetricIsSent() {
        val plain = TravelChoice(TravelMode.WALK)
        assertTrue(TravelCosting.shortestApplies(plain))
        assertTrue(TravelCosting.blockingShortest(plain).isEmpty())
        // Well-lit streets on: the request has no `shortest`, so the chip must not say Shortest.
        val lit = TravelChoice(TravelMode.WALK, setOf(RouteOption.WALK_LIT, RouteOption.BIKE_EASY))
        assertFalse(TravelCosting.shortestApplies(lit))
        for (o in RouteOption.forMode(TravelMode.WALK)) {
            val choice = TravelChoice(TravelMode.WALK, setOf(o))
            assertEquals(o.name, options(choice)!!.optJSONObject("pedestrian")?.optBoolean("shortest") == true, TravelCosting.shortestApplies(choice))
            assertFalse(o.name, TravelCosting.shortestApplies(choice))
        }
        // Picking Shortest switches off the walking options that override it (another mode's are kept).
        assertEquals(listOf(RouteOption.WALK_LIT), TravelCosting.blockingShortest(lit))
        val picked = TravelCosting.blockingShortest(lit).fold(lit) { c, o -> c.with(o, false) }
        assertTrue(TravelCosting.shortestApplies(picked))
        assertTrue(RouteOption.BIKE_EASY in picked.options)
        // Not a walk: no Shortest chip at all.
        assertFalse(TravelCosting.shortestApplies(TravelChoice(TravelMode.DRIVE)))
        assertTrue(TravelCosting.blockingShortest(TravelChoice(TravelMode.DRIVE, setOf(RouteOption.DRIVE_EASY))).isEmpty())
    }

    @Test
    fun avoidStepsRaisesTheStepPenaltyAndDropsTheShortestMetric() {
        val flat = options(TravelChoice(TravelMode.WALK, setOf(RouteOption.WALK_AVOID_STEPS)))!!.getJSONObject("pedestrian")
        assertEquals(480, flat.getInt("step_penalty"))
        assertTrue(flat.getDouble("use_hills") < 0.5)
        // The shortest metric is distance only and would ignore the penalty.
        assertFalse(flat.has("shortest"))
        assertFalse(flat.has("type")) // not the wheelchair profile, which forbids steps outright
        val both = options(TravelChoice(TravelMode.WALK, setOf(RouteOption.WALK_AVOID_STEPS, RouteOption.WALK_QUIETEST)))!!.getJSONObject("pedestrian")
        assertEquals(480, both.getInt("step_penalty"))
        assertTrue(both.getDouble("walkway_factor") < 1.0)
        // Never sent for another mode.
        assertEquals(null, options(TravelChoice(TravelMode.BIKE, setOf(RouteOption.WALK_AVOID_STEPS))))
    }

    @Test
    fun optionsOfOtherModesAreRememberedButNotSent() {
        val choice = TravelChoice(TravelMode.BIKE, setOf(RouteOption.DRIVE_AVOID_TOLLS, RouteOption.WALK_QUIETEST))
        assertEquals(emptySet<RouteOption>(), choice.active)
        assertFalse(body(choice).has("costing_options"))
        assertEquals(setOf(RouteOption.DRIVE_AVOID_TOLLS), choice.copy(mode = TravelMode.DRIVE).active)
    }

    @Test
    fun everyOptionBelongsToOneMode() {
        for (mode in TravelMode.entries) assertTrue(RouteOption.forMode(mode).all { it.mode == mode })
        assertTrue(RouteOption.WALK_QUIETEST in RouteOption.forMode(TravelMode.WALK))
        assertTrue(RouteOption.WALK_AVOID_STEPS in RouteOption.forMode(TravelMode.WALK))
    }

    @Test
    fun aStaleCostingOptionsKeyIsReplaced() {
        val withOld = JSONObject(ferrostar).put("costing_options", JSONObject().put("auto", JSONObject().put("use_tolls", 0.0))).toString()
        val bike = JSONObject(TravelCosting.applyTo(withOld, TravelChoice(TravelMode.BIKE)))
        assertFalse(bike.has("costing_options"))
        val quiet = JSONObject(TravelCosting.applyTo(withOld, TravelChoice(TravelMode.BIKE, setOf(RouteOption.BIKE_QUIET_STREETS))))
        assertEquals(listOf("bicycle"), quiet.getJSONObject("costing_options").keys().asSequence().toList())
    }

    // ---- The on-device provider: first request and reroutes keep the mode ----------------------

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-travel").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** Ferrostar's adapter as the core was configured: it may still be the Drive one ("auto"). */
    private class AutoAdapter : RouteAdapterInterface {
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val from = LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)
            val to = waypoints.single().coordinate.let { LngLat(it.lng, it.lat) }
            val body = RoutingFixtures.ferrostarValhallaBody(from, to, JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)))
            return RouteRequest.HttpPost(OfflineRouteProvider.PLACEHOLDER_ENDPOINT, emptyMap(), body.toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> =
            listOf(Route(emptyList(), BoundingBox(GeographicCoordinate(0.0, 0.0), GeographicCoordinate(0.0, 0.0)), 3600.0, emptyList(), emptyList()))
    }

    @Test
    fun firstRequestAndRerouteCarryTheTripsModeAndOptions() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val sent = mutableListOf<JSONObject>()
        val engine = object : RouteEngine {
            override fun route(requestJson: String): String = """{"code":"Ok","routes":[{"distance":3600}]}""".also { sent += JSONObject(requestJson) }
            override fun close() {}
        }
        val trip = TravelChoice(TravelMode.WALK, setOf(RouteOption.WALK_QUIETEST))
        val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(ams) }, AutoAdapter(), Dispatchers.Unconfined, travel = { trip })
        fun at(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)
        val dest = listOf(Waypoint(GeographicCoordinate(vondelpark.lat, vondelpark.lon), WaypointKind.BREAK))

        provider.getRoutes(at(CENTRAAL), dest) // first request
        provider.getRoutes(at(LngLat(4.8930, 52.3740)), dest) // reroute after a wrong turn near Dam

        assertEquals(2, sent.size)
        for (s in sent) {
            assertEquals("pedestrian", s.getString("costing"))
            assertEquals(0.5, s.getJSONObject("costing_options").getJSONObject("pedestrian").getDouble("walkway_factor"), 1e-9)
        }
        assertEquals(52.3740, sent[1].getJSONArray("locations").getJSONObject(0).getDouble("lat"), 1e-9)
    }

    @Test
    fun theProviderDefaultsToTheSharedChoice() = runBlocking {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val sent = mutableListOf<JSONObject>()
        val engine = object : RouteEngine {
            override fun route(requestJson: String): String = """{"code":"Ok","routes":[{"distance":1}]}""".also { sent += JSONObject(requestJson) }
            override fun close() {}
        }
        val before = TravelRouting.current
        try {
            TravelRouting.current = TravelChoice(TravelMode.BIKE)
            val provider = OfflineRouteProvider(OfflineRouter({ engine }), { listOf(ams) }, AutoAdapter(), Dispatchers.Unconfined)
            provider.getRoutes(
                UserLocation(GeographicCoordinate(CENTRAAL.lat, CENTRAAL.lon), 10.0, null, Instant.now(), null),
                listOf(Waypoint(GeographicCoordinate(vondelpark.lat, vondelpark.lon), WaypointKind.BREAK)),
            )
        } finally {
            TravelRouting.current = before
        }
        assertEquals("bicycle", sent.single().getString("costing"))
    }

    /** Key-order independent text of a JSON value (Android's org.json has no `similar`). */
    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":" + canonical(v.get(it)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.get(it)) }
        is Number -> v.toDouble().toString()
        is String -> "\"$v\""
        else -> v.toString()
    }
}
