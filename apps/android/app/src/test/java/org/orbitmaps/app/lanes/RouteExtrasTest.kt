package org.orbitmaps.app.lanes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.LngLat

/** What the router's answers carry for lanes and signs (fixtures: [LaneFixtures]). */
class RouteExtrasTest {

    @Test
    fun onDeviceAnswerCarriesIntersectionLanesAndSignposts() {
        val json = LaneFixtures.text("amsterdam-schiphol-route.json")
        val e = RouteExtras.parse(json).single()
        val osrmSteps = JSONObject(json).getJSONArray("routes").getJSONObject(0).getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        assertEquals(osrmSteps.length(), e.steps.size)
        // Packs built with the country stand-in (infra: prepare-admins.sh) name the country.
        assertEquals("NL", e.country)
        assertTrue(JSONObject(json).toString().contains("\"driving_side\":\"right\""))
        assertNotNull(e.geometry)
        // The A10 exit 14 (OSRM step 3): its destinations and exit number, from Valhalla's sign elements.
        assertEquals("A10: Amersfoort, Utrecht", e.steps[3].destinations)
        assertEquals("14", e.steps[3].exits)
        assertEquals("A4; E 19", e.steps[4].ref)
        // The maneuver's own intersection (first of the next step) has the full lane list: 5 lanes on the
        // approach, the right two valid, only one of them preferred (Valhalla's "active").
        val atExit = e.steps[2].lanePoints.first()
        assertEquals(listOf("left", "straight", "straight", "right", "right"), atExit.lanes.map { it.indications.single() })
        assertEquals(listOf(false, false, false, true, true), atExit.lanes.map { it.valid })
        assertEquals(listOf(false, false, false, false, true), atExit.lanes.map { it.active })
        assertEquals("right", atExit.lanes[3].validIndication) // valid, not preferred
        // The A10 approach passes many intersections with lane lists: 4 to 6 lanes.
        val counts = e.steps[3].lanePoints.map { it.lanes.size }.toSet()
        assertTrue(counts.toString(), counts.containsAll(setOf(4, 5, 6)))
        // No lane-access data reaches the app: nothing is closed.
        assertTrue(e.steps.flatMap { it.lanePoints }.flatMap { it.lanes }.none { it.closed })
    }

    @Test
    fun bannerLanesMatchTheIntersectionsLanes() {
        // Ferrostar keeps only the banner's lanes; they say the same as the intersection's list.
        val (route, _, extras) = LaneFixtures.amsterdam()
        val banner = RouteLanes.bannerLanes(route.steps[1])
        val point = extras!!.steps[2].lanePoints.first().lanes
        assertEquals(point.map { it.indications }, banner.map { it.indications })
        assertEquals(point.map { it.valid }, banner.map { it.valid })
        assertEquals(point.map { it.active }, banner.map { it.active })
    }

    @Test
    fun onlineAndPackAnswersParseTheSame() {
        // Macau's pack answer names its country (its tiles carry admins); Chinese names come through.
        val mo = RouteExtras.parse(LaneFixtures.text("macau-taipa-route.json")).single()
        assertEquals("MO", mo.country)
        assertTrue(mo.steps.any { it.destinations == "友誼大橋 Ponte da Amizade" })
        // The online answer (FOSSGIS, Delhi NCR) parses with the same code; that sample kept no lane lists.
        val delhi = JSONObject(LaneFixtures.text("delhi-cp-noida18-online.json"))
        val dl = RouteExtras.parse(delhi.getJSONObject("route").toString()).single()
        assertEquals(23, dl.steps.size)
        assertTrue(dl.steps.all { it.lanePoints.isEmpty() })
        assertEquals("AH1", dl.steps[13].destinations)
        // Broken or empty answers give nothing, never an exception.
        assertTrue(RouteExtras.parse("not json").isEmpty())
        assertEquals(1, RouteExtras.parse("""{"routes":[{"distance":1.0}]}""").size)
    }

    @Test
    fun traceGivesLaneCountsPerEdge() {
        val ams = RouteExtras.parseTrace(LaneFixtures.text("amsterdam-schiphol-trace.json"))!!
        // Ring A10 and A4: 3 to 6 lanes, every edge one-way in the direction driven.
        assertTrue(ams.any { it.roadClass == "motorway" && it.lanes == 5 })
        assertTrue(ams.all { it.oneWay == true })
        assertTrue(ams.any { it.ramp })
        // Runs are contiguous along the shape and merged where nothing changes.
        for ((a, b) in ams.zipWithNext()) assertTrue(a.endIndex <= b.beginIndex)
        assertTrue(ams.zipWithNext().none { (a, b) -> a.endIndex == b.beginIndex && a.lanes == b.lanes && a.oneWay == b.oneWay && a.roadClass == b.roadClass && a.ramp == b.ramp })
        // Macau has two-way streets ("both"): the lanes lie on the driving side of the line there.
        val mo = RouteExtras.parseTrace(LaneFixtures.text("macau-taipa-trace.json"))!!
        assertTrue(mo.any { it.oneWay == false })
        assertNull(RouteExtras.parseTrace("""{"edges":[]}"""))
    }

    @Test
    fun traceWithoutShapeIndicesIsPlacedByLength() {
        // The web prototype's online trace (Delhi NCR) has lane counts and lengths, no shape indices.
        val delhi = JSONObject(LaneFixtures.text("delhi-cp-noida18-online.json"))
        val line = LaneFixtures.decode(delhi.getJSONObject("route").getJSONArray("routes").getJSONObject(0).getString("geometry")).map { LngLat(it.lng, it.lat) }
        val cum = cumulative(line)
        val runs = RouteExtras.parseTrace(delhi.getJSONObject("attributes").toString(), cum)!!
        assertTrue(runs.first().beginIndex == 0)
        assertTrue(runs.last().endIndex in line.size - 3 until line.size)
        // Inner Circle (Connaught Place) is 3 lanes; DND Flyway and the Noida link 3–4.
        assertTrue(runs.any { it.lanes == 3 })
        assertTrue(runs.all { it.oneWay == null })
        assertNull(RouteExtras.parseTrace(delhi.getJSONObject("attributes").toString()))
    }

    @Test
    fun traceRequestAsksForLaneAttributesOnly() {
        val r = JSONObject(RouteExtras.traceRequest("abc\\def", "auto"))
        assertEquals("edge_walk", r.getString("shape_match"))
        assertEquals("abc\\def", r.getString("encoded_polyline")) // polyline backslashes survive
        val attrs = r.getJSONObject("filters").getJSONArray("attributes").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("edge.lane_count" in attrs && "edge.traversability" in attrs && "edge.begin_shape_index" in attrs)
        // The same call tells the map where the route is on a bridge or in a tunnel: no second request.
        assertTrue("edge.bridge" in attrs && "edge.tunnel" in attrs)
        assertFalse(attrs.any { it.contains("names") || it.contains("speed") })
    }

    /** A trace answer of [n] edges, one shape point each, with these [bridges] and [tunnels] (edge indices). */
    private fun trace(n: Int, bridges: Set<Int> = emptySet(), tunnels: Set<Int> = emptySet()): String {
        val edges = (0 until n).joinToString(",") { i ->
            val flags = (if (i in bridges) ",\"bridge\":true" else ",\"bridge\":false") + if (i in tunnels) ",\"tunnel\":true" else ""
            """{"lane_count":2,"begin_shape_index":$i,"end_shape_index":${i + 1}$flags}"""
        }
        return """{"edges":[$edges]}"""
    }

    @Test
    fun traceGivesTheBridgesAndTunnelsAlongTheRoute() {
        // Edges 2-3 a flyover (two edges, one run), 6 an underpass tagged as a tunnel.
        val b = RouteExtras.parseBrunnels(trace(9, bridges = setOf(2, 3), tunnels = setOf(6)))!!
        assertEquals(listOf(BrunnelRun(2, 4, bridge = true), BrunnelRun(6, 7, bridge = false)), b.runs)
        assertEquals(9, b.lastIndex)
        // On the ground all the way: known, and empty.
        assertEquals(Brunnels(emptyList(), 4), RouteExtras.parseBrunnels(trace(4)))
        // A bridge straight after a tunnel stays two runs.
        assertEquals(2, RouteExtras.parseBrunnels(trace(3, bridges = setOf(1), tunnels = setOf(0)))!!.runs.size)
    }

    @Test
    fun aDoubtfulTraceHasNoBridgesRatherThanMisplacedOnes() {
        assertNull(RouteExtras.parseBrunnels("""{"edges":[]}"""))
        assertNull(RouteExtras.parseBrunnels("not json"))
        // No shape indices (the online prototype's trace), a gap, an overlap, a start past 0.
        assertNull(RouteExtras.parseBrunnels("""{"edges":[{"bridge":true,"length":0.2}]}"""))
        assertNull(RouteExtras.parseBrunnels("""{"edges":[{"begin_shape_index":0,"end_shape_index":2},{"begin_shape_index":3,"end_shape_index":4}]}"""))
        assertNull(RouteExtras.parseBrunnels("""{"edges":[{"begin_shape_index":0,"end_shape_index":2},{"begin_shape_index":1,"end_shape_index":4}]}"""))
        assertNull(RouteExtras.parseBrunnels("""{"edges":[{"begin_shape_index":1,"end_shape_index":2}]}"""))
    }

    @Test
    fun traceGivesTheRoadsAlongTheRouteForTheEstimatedLimit() {
        val r = JSONObject(RouteExtras.traceRequest("abc", "auto"))
        val attrs = r.getJSONObject("filters").getJSONArray("attributes").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("edge.density" in attrs && "edge.road_class" in attrs && "edge.use" in attrs)
        val json = """{"edges":[
            {"road_class":"primary","use":"road","density":12,"begin_shape_index":0,"end_shape_index":2},
            {"road_class":"residential","use":"road","density":12,"begin_shape_index":2,"end_shape_index":3},
            {"road_class":"residential","use":"road","density":12,"begin_shape_index":3,"end_shape_index":5},
            {"road_class":"residential","use":"road","begin_shape_index":5,"end_shape_index":6}
        ]}"""
        val roads = RouteExtras.parseRoads(json)!!
        // Edges described alike are one run; a missing density is unknown, not 0.
        assertEquals(
            listOf(RoadRun(0, 2, "primary", "road", 12), RoadRun(2, 5, "residential", "road", 12), RoadRun(5, 6, "residential", "road", null)),
            roads.runs,
        )
        assertEquals(6, roads.lastIndex)
        assertEquals("primary", roads.at(0)!!.roadClass)
        assertEquals("primary", roads.at(1)!!.roadClass)
        assertEquals("residential", roads.at(2)!!.roadClass)
        assertEquals(12, roads.at(4)!!.density)
        assertNull(roads.at(5)!!.density)
        assertNull(roads.at(6))
        assertNull(roads.at(-1))
        // Doubtful answers are unknown, as for the bridges.
        assertNull(RouteExtras.parseRoads("""{"edges":[]}"""))
        assertNull(RouteExtras.parseRoads("""{"edges":[{"road_class":"trunk","length":0.2}]}"""))
        assertNull(RouteExtras.parseRoads("""{"edges":[{"begin_shape_index":0,"end_shape_index":2},{"begin_shape_index":3,"end_shape_index":4}]}"""))
        // Metres along the line → its segment.
        val cum = doubleArrayOf(0.0, 10.0, 25.0, 40.0)
        assertEquals(0, RoadRuns.segmentAt(cum, 0.0))
        assertEquals(0, RoadRuns.segmentAt(cum, 9.9))
        assertEquals(1, RoadRuns.segmentAt(cum, 10.0))
        assertEquals(2, RoadRuns.segmentAt(cum, 39.0))
        assertEquals(2, RoadRuns.segmentAt(cum, 99.0))
        assertEquals(0, RoadRuns.segmentAt(cum, -5.0))
        // They travel with the lane counts and the bridges.
        val e = RouteExtras.parse(LaneFixtures.text("amsterdam-schiphol-route.json")).single()
        val traced = e.withTrace(null, null, roads)
        assertSame(roads, traced.roads)
        assertSame(roads, traced.withLaneCounts(emptyList()).roads)
    }

    @Test
    fun theRealOnDeviceTracesCoverTheirRoutesPointForPoint() {
        // valhalla_service over the packs' tiles (LaneFixtures): the edges run from the route's first
        // shape point to its last, so the bridges' indices are the route line's.
        for ((route, trace) in listOf("amsterdam-schiphol-route.json" to "amsterdam-schiphol-trace.json", "macau-taipa-route.json" to "macau-taipa-trace.json")) {
            val r = LaneFixtures.ferrostarRoute(LaneFixtures.text(route))
            val b = RouteExtras.parseBrunnels(LaneFixtures.text(trace))!!
            assertEquals(r.geometry.size - 1, b.lastIndex)
            // The roads (for the estimated limit) are placed the same way.
            val roads = RouteExtras.parseRoads(LaneFixtures.text(trace))!!
            assertEquals(r.geometry.size - 1, roads.lastIndex)
            assertTrue(roads.runs.all { it.roadClass != null })
        }
    }

    @Test
    fun laneCountsAndBridgesTravelTogether() {
        val e = RouteExtras.parse(LaneFixtures.text("amsterdam-schiphol-route.json")).single()
        val b = Brunnels(listOf(BrunnelRun(3, 5, true)), 611)
        val traced = e.withTrace(null, b)
        assertSame(b, traced.brunnels)
        assertSame(b, traced.withLaneCounts(emptyList()).brunnels)
        assertNull(e.brunnels)
    }

    @Test
    fun extrasAreRememberedPerRouteObject() {
        val (route, _, _) = LaneFixtures.amsterdam(withExtras = false)
        val e = RouteExtras.parse(LaneFixtures.text("amsterdam-schiphol-route.json"))
        assertNull(RouteExtras.of(route))
        RouteExtras.remember(listOf(route), e)
        assertSame(e.single(), RouteExtras.of(route))
        // A structurally equal copy is another route (identity, as for "Online route").
        assertNull(RouteExtras.of(route.copy()))
        // A count mismatch is ignored rather than mis-assigned.
        val (other, _, _) = LaneFixtures.macau(withExtras = false)
        RouteExtras.remember(listOf(other), emptyList())
        assertNull(RouteExtras.of(other))
    }
}
