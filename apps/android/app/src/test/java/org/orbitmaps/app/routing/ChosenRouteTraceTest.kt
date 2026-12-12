package org.orbitmaps.app.routing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.map.RouteLevel
import org.orbitmaps.app.map.RouteLevels
import org.orbitmaps.app.nav.ChosenRoute
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.RoutePrep
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * On the phone only the first route of an answer is traced before the routes show; an
 * alternative is traced once it is chosen, once, and the option is then built again on what
 * the trace found (its bridges on the map, its roads for the estimated limit).
 */
class ChosenRouteTraceTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-chosen-trace").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** Ten points from Centraal to Schiphol, the middle ones [i] steps aside so the routes differ. */
    private fun line(i: Int) = (0 until POINTS).map { k ->
        val t = k / (POINTS - 1.0)
        val aside = if (k == 0 || k == POINTS - 1) 0.0 else i * 0.002
        GeographicCoordinate(CENTRAAL.lat + (SCHIPHOL.lat - CENTRAAL.lat) * t + aside, CENTRAAL.lon + (SCHIPHOL.lon - CENTRAAL.lon) * t)
    }

    /** An OSRM answer with [n] routes whose shapes are "g0", "g1", … (only the trace request carries them). */
    private fun osrm(n: Int) = JSONObject()
        .put("code", "Ok")
        .put("routes", JSONArray((0 until n).map { JSONObject().put("distance", 700.0 + it).put("geometry", "g$it").put("legs", JSONArray()) }))
        .toString()

    /** A trace answer over the ten points: ground, a bridge from point 3 to 6, ground. */
    private val trace = JSONObject().put(
        "edges",
        JSONArray(
            listOf(
                edge(0, 3, bridge = false, roadClass = "primary"),
                edge(3, 6, bridge = true, roadClass = "trunk"),
                edge(6, POINTS - 1, bridge = false, roadClass = "primary"),
            ),
        ),
    ).toString()

    private fun edge(b: Int, e: Int, bridge: Boolean, roadClass: String) = JSONObject()
        .put("begin_shape_index", b).put("end_shape_index", e).put("lane_count", 2).put("road_class", roadClass)
        .put("use", "road").put("traversability", "forward").put("density", 10).put("bridge", bridge)

    /** Builds the request as Ferrostar's adapter would; one Ferrostar route per OSRM route, each a line of its own. */
    private inner class Adapter : RouteAdapterInterface {
        override fun generateRequest(userLocation: UserLocation, waypoints: List<Waypoint>): RouteRequest {
            val from = LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)
            val to = waypoints.single().coordinate.let { LngLat(it.lng, it.lat) }
            return RouteRequest.HttpPost("http://x.invalid", emptyMap(), RoutingFixtures.ferrostarValhallaBody(from, to, JSONObject().put("alternates", 2)).toByteArray())
        }

        override fun parseResponse(response: ByteArray): List<Route> {
            val routes = JSONObject(String(response)).getJSONArray("routes")
            return (0 until routes.length()).map { i ->
                val g = line(i)
                Route(g, BoundingBox(g.first(), g.last()), routes.getJSONObject(i).getDouble("distance"), emptyList(), emptyList())
            }
        }
    }

    /** Answers every route request with [answer] and every trace with [trace], counting the traces and keeping their requests. */
    private inner class Engine(private val answer: String, private val hold: CountDownLatch? = null) : RouteEngine {
        val routes = mutableListOf<String>()
        val traces = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
        override fun route(requestJson: String): String = answer.also { routes += requestJson }
        override fun traceAttributes(requestJson: String): String {
            traces += JSONObject(requestJson)
            if (traces.size > 1) hold?.await(5, TimeUnit.SECONDS)
            return trace
        }
        override fun close() {}
    }

    private fun location(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)

    private fun provider(engine: Engine, travel: () -> TravelChoice = { TravelChoice() }, reroute: Boolean = false) = OfflineRouteProvider(
        OfflineRouter({ engine }), { listOf(region(root, "amsterdam", AMSTERDAM_BBOX)) }, Adapter(), Dispatchers.Unconfined,
        travel = travel, isReroute = { reroute },
    )

    private fun plan(p: OfflineRouteProvider): List<Route> = runBlocking {
        p.getRoutes(location(CENTRAAL), listOf(Waypoint(GeographicCoordinate(SCHIPHOL.lat, SCHIPHOL.lon), WaypointKind.BREAK)))
    }

    @Test
    fun aPlanWithThreeRoutesTracesOnlyTheFirst() {
        val engine = Engine(osrm(3))
        val routes = plan(provider(engine))
        assertEquals(3, routes.size)
        assertEquals(1, engine.traces.size)
        assertEquals("g0", engine.traces.single().getString("encoded_polyline"))
        val first = RouteExtras.of(routes[0])!!
        assertFalse(first.tracePending)
        assertNotNull(first.laneCounts)
        assertNotNull(first.brunnels)
        assertNotNull(first.roads)
        for (alt in routes.drop(1)) {
            assertTrue(RouteExtras.isPending(alt))
            // Its answer's own data (steps, shape) is there at once; only the trace's is not.
            assertNotNull(RouteExtras.of(alt)!!.geometry)
            assertNull(RouteExtras.of(alt)!!.laneCounts)
            assertNull(RouteExtras.of(alt)!!.brunnels)
        }
    }

    @Test
    fun eachAlternativeIsTracedOnceWhenChosen() {
        val engine = Engine(osrm(3))
        val routes = plan(provider(engine))
        // Chosen: one trace over that route's own shape.
        assertTrue(RouteExtras.complete(routes[2]))
        assertEquals(2, engine.traces.size)
        assertEquals("g2", engine.traces.last().getString("encoded_polyline"))
        val extras = RouteExtras.of(routes[2])!!
        assertFalse(extras.tracePending)
        assertNotNull(extras.laneCounts)
        assertEquals(listOf(true), extras.brunnels!!.runs.map { it.bridge })
        // Chosen again, or the first route chosen back: no more traces.
        assertFalse(RouteExtras.complete(routes[2]))
        assertFalse(RouteExtras.complete(routes[0]))
        assertEquals(2, engine.traces.size)
        // The other alternative, through the route sheet's path: one more, so 1 + 1 per alternative chosen.
        val infos = RoutePrep.prepare(routes, TravelMode.DRIVE).routes
        assertNotNull(ChosenRoute.traced(infos[1]))
        assertEquals(3, engine.traces.size)
        assertNull(ChosenRoute.traced(infos[0]))
        assertEquals(3, engine.traces.size)
    }

    @Test
    fun aRerouteTracesItsOneRouteAndLeavesNothingForLater() {
        val engine = Engine(osrm(1))
        val routes = plan(provider(engine, reroute = true))
        assertEquals(0, JSONObject(engine.routes.single()).getInt("alternates"))
        assertEquals(1, engine.traces.size)
        assertFalse(RouteExtras.isPending(routes.single()))
        assertNotNull(RouteExtras.of(routes.single())!!.brunnels)
        assertFalse(RouteExtras.complete(routes.single()))
        assertEquals(1, engine.traces.size)
    }

    @Test
    fun theLaterTraceKeepsTheRequestsCostingAndACancelledCallerLeavesItToRun() {
        val engine = Engine(osrm(2))
        var choice = TravelChoice(TravelMode.TWO_WHEELER)
        val routes = plan(provider(engine, travel = { choice }))
        // The mode changed on the sheet since: the alternative is still traced for the mode it was routed for.
        choice = TravelChoice(TravelMode.DRIVE)
        try {
            RouteExtras.complete(routes[1]) { throw CancellationException("not wanted") }
            fail("expected the cancellation")
        } catch (e: CancellationException) {
            // A caller that no longer wanted it.
        }
        assertEquals(1, engine.traces.size)
        assertTrue(RouteExtras.isPending(routes[1]))
        assertTrue(RouteExtras.complete(routes[1]))
        assertEquals(2, engine.traces.size)
        assertEquals("motor_scooter", engine.traces.last().getString("costing"))
    }

    @Test
    fun walkingAndOnlineRoutesLeaveNoTraceForLater() {
        val engine = Engine(osrm(3))
        val routes = plan(provider(engine, travel = { TravelChoice(TravelMode.WALK) }))
        assertTrue(engine.traces.isEmpty())
        assertTrue(routes.none { RouteExtras.isPending(it) })
        assertFalse(RouteExtras.complete(routes[1]))
        assertTrue(engine.traces.isEmpty())
    }

    @Test
    fun twoCallersForOneAlternativeShareOneTrace() {
        val hold = CountDownLatch(1)
        val engine = Engine(osrm(3), hold)
        val routes = plan(provider(engine))
        val results = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        // The route sheet's selection, then Start while its trace is still running.
        val a = thread { results += RouteExtras.complete(routes[1]) }
        while (engine.traces.size < 2) Thread.sleep(5)
        val b = thread { results += RouteExtras.complete(routes[1]) }
        Thread.sleep(50)
        hold.countDown()
        a.join(5_000)
        b.join(5_000)
        assertEquals(2, engine.traces.size)
        assertEquals(2, results.size)
        assertNotNull(RouteExtras.of(routes[1])!!.brunnels)
    }

    @Test
    fun theChosenOptionIsBuiltAgainOnItsTrace() {
        val engine = Engine(osrm(3))
        val routes = plan(provider(engine))
        val sheet = RoutePrep.prepare(routes, TravelMode.DRIVE).routes
        val alt = sheet[1]
        // Before: drawn as one raised line (no bridges known), no road for the estimated limit.
        assertTrue(RouteLevels.isUnknown(alt.levels))
        assertNull(alt.roadAt(100.0))
        assertFalse(alt.extrasChanged())

        val fresh = ChosenRoute.traced(alt)!!
        // The extras landed: the old model knows it is behind, and reads the roads through at once.
        assertTrue(alt.extrasChanged())
        assertEquals("primary", alt.roadAt(10.0)?.roadClass)
        // The new one draws the bridge on its own level, and keeps everything the trace does not change.
        assertFalse(fresh.extrasChanged())
        assertSame(alt.route, fresh.route)
        assertEquals(alt.index, fresh.index)
        assertSame(alt.line, fresh.line)
        assertSame(alt.cum, fresh.cum)
        assertSame(alt.runs, fresh.runs)
        assertSame(alt.highway, fresh.highway)
        assertSame(alt.colorStops, fresh.colorStops)
        assertEquals(alt.length, fresh.length, 0.0)
        assertEquals(alt.via, fresh.via)
        assertTrue(fresh.levels.any { it.bridge && it.level == RouteLevel.RAISED })
        assertTrue(fresh.levels.any { it.level == RouteLevel.GROUND })
        assertTrue(fresh.levelsGeoJson != alt.levelsGeoJson)
        assertTrue(fresh.alternateFeatures != alt.alternateFeatures)
        assertEquals("trunk", fresh.roadAt(alt.cum[4])?.roadClass)

        // Put in place on the route sheet: the same options, the chosen one rebuilt.
        val swapped = ChosenRoute.swap(sheet, fresh)!!
        assertSame(fresh, swapped[1])
        assertSame(sheet[0], swapped[0])
        assertSame(sheet[2], swapped[2])
        assertTrue(ChosenRoute.sameRoutes(sheet, swapped))
        assertNull(ChosenRoute.swap(swapped, fresh))
        // A newer request's options: nothing to put in place, and not the same routes.
        val newer = RoutePrep.prepare(plan(provider(Engine(osrm(3)))), TravelMode.DRIVE).routes
        assertNull(ChosenRoute.swap(newer, fresh))
        assertFalse(ChosenRoute.sameRoutes(sheet, newer))
        // A second caller holding the old option (Start pressed meanwhile) gets it rebuilt too, with no new trace.
        val traces = engine.traces.size
        assertNotNull(ChosenRoute.traced(alt))
        assertEquals(traces, engine.traces.size)
        assertNull(ChosenRoute.traced(fresh))
    }

    @Test
    fun theFirstRouteIsShownWithItsExtras() {
        val engine = Engine(osrm(3))
        val first = RoutePrep.prepare(plan(provider(engine)), TravelMode.DRIVE).routes[0]
        assertFalse(RouteLevels.isUnknown(first.levels))
        assertEquals("primary", first.roadAt(10.0)?.roadClass)
        assertNull(ChosenRoute.traced(first))
        assertEquals(1, engine.traces.size)
    }

    @Test
    fun aModelBuiltBeforeItsExtrasIsNotBehind() {
        val g = line(0)
        val r = Route(g, BoundingBox(g.first(), g.last()), 700.0, emptyList(), emptyList())
        val info = RouteInfo(r, 0)
        // Nothing read yet: whatever lands first is what its levels will read.
        assertFalse(info.extrasChanged())
        RouteExtras.remember(listOf(r), listOf(RouteExtras(emptyList(), null, "g").withTrace(null, RouteExtras.parseBrunnels(trace), RouteExtras.parseRoads(trace))))
        assertFalse(info.extrasChanged())
        assertFalse(RouteLevels.isUnknown(info.levels))
    }

    private companion object {
        const val POINTS = 10
    }
}
