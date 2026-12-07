package org.orbitmaps.app.routing

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.routing.CrossFixtures.line
import org.orbitmaps.app.routing.CrossFixtures.route
import org.orbitmaps.app.routing.RoutingFixtures.region
import uniffi.ferrostar.ManeuverType
import java.io.File
import java.nio.file.Files

class CrossRegionRouterTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-cross-router").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val delhi = LngLat(77.2167, 28.6315)
    private val jaipur = LngLat(75.7873, 26.9124)
    private val delhiBox = listOf(76.8, 28.3, 77.6, 28.9)
    private val rajasthanBox = listOf(69.5, 23.0, 78.3, 30.2)

    private val delhiRegion get() = region(root, "delhi-ncr", delhiBox, name = "Delhi NCR")
    private val rajasthanRegion get() = region(root, "rajasthan", rajasthanBox, name = "Rajasthan")

    private fun gate(lon: Double, lat: Double, rank: Int = 2, label: String = "NH 48") = Gateway(LngLat(lon, lat), rank, GateDir.BOTH, 225.0, label)

    private class Call(val region: String, val from: LngLat, val startHeading: Double?, val to: LngLat, val endHeading: Double?)

    /**
     * A fake engine: each region has roads only inside its own [roads] box, a speed, and may be slowed
     * (a factor on the time of any part that starts or ends at a given point).
     */
    private class FakeLegs(
        val roads: Map<String, List<Double>>,
        val speeds: Map<String, Double> = emptyMap(),
        val slow: Map<LngLat, Double> = emptyMap(),
        val failAt: Set<LngLat> = emptySet(),
        val backtrack: Set<LngLat> = emptySet(),
        val snapOffset: Double = 0.0,
    ) : LegRouter {
        val calls = mutableListOf<Call>()

        private fun on(id: String, p: LngLat) = roads.getValue(id).let { b -> p.lon in b[0]..b[2] && p.lat in b[1]..b[3] }

        override fun route(region: InstalledRegion, from: LngLat, startHeading: Double?, to: LngLat, endHeading: Double?): RoutePart? {
            val id = region.pack.id
            calls += Call(id, from, startHeading, to, endHeading)
            if (!on(id, from) || !on(id, to) || from in failAt || to in failAt) return null
            val factor = (slow[from] ?: 1.0) * (slow[to] ?: 1.0)
            val speed = (speeds[id] ?: 20.0) / factor
            var pts = line(from, to, 5)
            if (from in backtrack) {
                // Sets off back the way it came: the first point is the seam, the next is "behind" it.
                val behind = LngLat(from.lon + 0.01, from.lat + 0.01)
                pts = listOf(from, behind) + line(behind, to, 4)
            }
            if (snapOffset != 0.0) pts = listOf(LngLat(pts[0].lon + snapOffset, pts[0].lat)) + pts.drop(1)
            return RoutePart(route(pts, speed = speed))
        }
    }

    private val gates = { map: Map<String, List<Gateway>> -> { r: InstalledRegion -> RegionGateways(true, map[r.pack.id].orEmpty()) } }

    private val g1 = gate(76.82, 28.31, label = "NH 48")
    private val g2 = gate(76.90, 28.36, label = "NH 52")

    private fun router(legs: FakeLegs, vararg list: Pair<String, List<Gateway>>, max: Int = 16) =
        CrossRegionRouter(gates(list.toMap()), legs, max)

    private val standardRoads = mapOf("delhi-ncr" to delhiBox, "rajasthan" to listOf(69.5, 23.0, 77.0, 30.2))

    @Test
    fun aTripBetweenTwoRegionsIsTwoPartsJoinedAtTheGateway() {
        val legs = FakeLegs(standardRoads)
        val result = router(legs, "delhi-ncr" to listOf(g1)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), startHeading = 90.0)
        val route = (result as CrossResult.Routes).routes.single().route
        assertEquals(delhi.lon, route.geometry.first().lng, 1e-9)
        assertEquals(jaipur.lon, route.geometry.last().lng, 1e-9)
        // The gateway is on the line once, with no arrive step at it.
        assertEquals(1, route.geometry.count { it.lng == g1.at.lon && it.lat == g1.at.lat })
        val arrives = route.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE }
        assertEquals(1, arrives)
        // First the whole trip in one region (Rajasthan holds both boxes: no road at Delhi), then Delhi's part, then Rajasthan's.
        assertEquals(listOf("rajasthan", "delhi-ncr", "rajasthan"), legs.calls.map { it.region })
    }

    @Test
    fun theHeadingsKeepTheSeamOnOneRoadInOneDirection() {
        val legs = FakeLegs(standardRoads)
        router(legs, "delhi-ncr" to listOf(g1)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), startHeading = 90.0)
        val first = legs.calls[1]
        val second = legs.calls[2]
        assertEquals("delhi-ncr", first.region)
        assertEquals(90.0, first.startHeading)
        assertEquals(g1.outBearing, first.endHeading!!, 1e-9)
        assertEquals(g1.outBearing, second.startHeading!!, 1e-9)
        assertEquals(null, second.endHeading)
        assertEquals(g1.at, first.to)
        assertEquals(g1.at, second.from)
    }

    @Test
    fun theRealDurationsPickTheCrossingNotTheStraightLine() {
        // g1 is the shorter detour but its road is slow: g2 wins on time.
        val legs = FakeLegs(standardRoads, slow = mapOf(g1.at to 3.0))
        val result = router(legs, "delhi-ncr" to listOf(g1, g2)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        val routes = (result as CrossResult.Routes).routes
        assertEquals(2, routes.size)
        assertTrue(routes[0].route.geometry.any { it.lng == g2.at.lon })
        assertTrue(routes[1].route.geometry.any { it.lng == g1.at.lon })
        assertTrue(RouteStitch.durationOf(routes[0].route) < RouteStitch.durationOf(routes[1].route))
    }

    @Test
    fun aCrossingTheRegionsCannotRouteThroughIsLeftOut() {
        val legs = FakeLegs(standardRoads, failAt = setOf(g1.at))
        val result = router(legs, "delhi-ncr" to listOf(g1, g2)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        val routes = (result as CrossResult.Routes).routes
        assertEquals(1, routes.size)
        assertTrue(routes[0].route.geometry.any { it.lng == g2.at.lon })
    }

    @Test
    fun noWorkingCrossingIsAFailureThatNamesTheGap() {
        val legs = FakeLegs(standardRoads, failAt = setOf(g1.at))
        val result = router(legs, "delhi-ncr" to listOf(g1)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        assertEquals(CrossGap.NO_CROSSING, (result as CrossResult.Failed).gap)
    }

    @Test
    fun aPartThatStartsFarFromItsPointMeansTheRegionHasNoRoadThere() {
        // Valhalla snaps to the nearest road within tens of km: a 5 km snap at the start is not a route from there.
        val legs = FakeLegs(standardRoads, snapOffset = 0.06)
        val result = router(legs, "delhi-ncr" to listOf(g1)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        assertTrue(result is CrossResult.Failed)
    }

    @Test
    fun aSeamThatSendsTheNextPartBackTheWayItCameIsNotUsed() {
        val legs = FakeLegs(standardRoads, backtrack = setOf(g1.at))
        val result = router(legs, "delhi-ncr" to listOf(g1, g2)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        val routes = (result as CrossResult.Routes).routes
        assertEquals(1, routes.size)
        assertFalse(routes[0].route.geometry.any { it.lng == g1.at.lon && it.lat == g1.at.lat })
    }

    @Test
    fun turnsBackIsDecidedFromTheLastAndFirstMetresOfTheParts() {
        val a = LngLat(77.0, 28.0)
        val seam = LngLat(76.9, 28.0)
        val west = LngLat(76.7, 28.0)
        val straight = CrossRegionRouter.turnsBackAt(route(line(a, seam, 3)), route(line(seam, west, 3)))
        val back = CrossRegionRouter.turnsBackAt(route(line(a, seam, 3)), route(line(seam, a, 3)))
        assertFalse(straight)
        assertTrue(back)
    }

    @Test
    fun aRerouteTriesFewerCandidates() {
        val many = listOf(g1, g2, gate(77.0, 28.40, label = "c"), gate(77.1, 28.45, label = "d"))
        val first = FakeLegs(standardRoads)
        router(first, "delhi-ncr" to many).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null, reroute = false)
        val again = FakeLegs(standardRoads)
        router(again, "delhi-ncr" to many).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null, reroute = true)
        assertTrue("${first.calls.size} vs ${again.calls.size}", again.calls.size < first.calls.size)
        // 1 whole-trip attempt, then Delhi's and Rajasthan's part of each of the two candidates.
        assertEquals(1 + 2 * CrossRegionRouter.REROUTE_PLANS, again.calls.size)
    }

    @Test
    fun theBudgetStopsAnEndlessSearch() {
        val legs = FakeLegs(standardRoads, failAt = setOf(g1.at, g2.at))
        router(legs, "delhi-ncr" to listOf(g1, g2), max = 2).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        assertEquals(2, legs.calls.size)
    }

    @Test
    fun theLastPairOfATripWithStopsIsNotStarvedByTheFirst() {
        // Delhi, a stop in Jaipur, back to Delhi, on to Jaipur: each pair crosses the border and tries
        // three crossings (7 part requests a pair). One budget for the whole trip ran out on the third pair.
        val g3 = gate(77.0, 28.40, label = "NH 9")
        val legs = FakeLegs(standardRoads)
        val result = router(legs, "delhi-ncr" to listOf(g1, g2, g3)).route(
            listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur, delhi, jaipur), null,
        )
        assertTrue("$result", result is CrossResult.Routes)
        val route = (result as CrossResult.Routes).routes.first().route
        assertEquals(jaipur.lon, route.geometry.last().lng, 1e-9)
        // The two stops and the destination.
        assertEquals(3, route.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE })
        assertTrue(legs.calls.size > 16)
    }

    @Test
    fun aPairWhoseBudgetRanOutIsNotSaidAsNoRoadJoiningTheRegions() {
        val legs = FakeLegs(standardRoads, failAt = setOf(g1.at, g2.at))
        val result = router(legs, "delhi-ncr" to listOf(g1, g2), max = 2).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        assertEquals(CrossGap.TOO_MANY_PARTS, (result as CrossResult.Failed).gap)
        val text = CrossRegion.message(CrossGap.TOO_MANY_PARTS, emptyList())!!
        assertFalse(text.contains("no road joins"))
        assertTrue(text.contains("fewer stops"))
    }

    @Test
    fun theWholeTripHasACapToo() {
        // Eleven border crossings in one trip: the phone does not work out parts without end.
        val legs = FakeLegs(standardRoads)
        val many = List(12) { if (it % 2 == 0) delhi else jaipur }
        val result = CrossRegionRouter(gates(mapOf("delhi-ncr" to listOf(g1, g2))), legs, maxPartRequests = 20, maxTripRequests = 10)
            .route(listOf(delhiRegion, rajasthanRegion), many, null)
        assertEquals(CrossGap.TOO_MANY_PARTS, (result as CrossResult.Failed).gap)
        assertTrue("${legs.calls.size}", legs.calls.size <= 10)
    }

    @Test
    fun eachPairGetsAnEvenShareOfWhatIsLeft() {
        assertEquals(16, CrossRegionRouter.pairShare(tripLeft = 48, pairsLeft = 3, perPair = 20))
        assertEquals(20, CrossRegionRouter.pairShare(tripLeft = 48, pairsLeft = 1, perPair = 20))
        // Many stops: at least a few requests each while any are left, never more than are left.
        assertEquals(CrossRegionRouter.MIN_PAIR_REQUESTS, CrossRegionRouter.pairShare(tripLeft = 48, pairsLeft = 30, perPair = 20))
        assertEquals(2, CrossRegionRouter.pairShare(tripLeft = 2, pairsLeft = 5, perPair = 20))
        assertEquals(0, CrossRegionRouter.pairShare(tripLeft = 0, pairsLeft = 1, perPair = 20))
    }

    @Test
    fun aCancelledRequestStopsBetweenParts() {
        val legs = FakeLegs(standardRoads)
        val superseded = { if (legs.calls.size >= 2) throw kotlinx.coroutines.CancellationException("a newer request") }
        try {
            router(legs, "delhi-ncr" to listOf(g1, g2)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null, checkActive = superseded)
            org.junit.Assert.fail("expected the request to stop")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // stopped
        }
        // The whole-trip try and one part; the other parts were never asked for.
        assertEquals(2, legs.calls.size)
    }

    @Test
    fun partsAreRoutedStageByStageAndRegionByRegion() {
        val three = region(root, "gujarat", listOf(68.1, 20.1, 74.5, 24.7), name = "Gujarat")
        val ahmedabad = LngLat(72.5714, 23.0225)
        val bc = gate(73.0, 24.6, label = "B-C")
        val roads = mapOf("delhi-ncr" to delhiBox, "rajasthan" to listOf(69.5, 24.0, 77.0, 30.2), "gujarat" to listOf(68.1, 20.1, 74.5, 24.7))
        val legs = FakeLegs(roads)
        val result = router(legs, "delhi-ncr" to listOf(g1, g2), "rajasthan" to listOf(bc))
            .route(listOf(delhiRegion, rajasthanRegion, three), listOf(delhi, ahmedabad), null)
        assertTrue(result is CrossResult.Routes)
        val order = legs.calls.map { it.region }
        // Stage by stage: every part Delhi routes comes before any of Gujarat's.
        assertTrue("$order", order.lastIndexOf("delhi-ncr") < order.indexOf("gujarat"))
        val route = (result as CrossResult.Routes).routes.first().route
        assertEquals(1, route.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE })
    }

    @Test
    fun aStopInTheFirstRegionKeepsItsArriveStepAndTheRestCrosses() {
        val stop = LngLat(77.1, 28.5)
        val legs = FakeLegs(standardRoads)
        val result = router(legs, "delhi-ncr" to listOf(g1)).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, stop, jaipur), null)
        val route = (result as CrossResult.Routes).routes.single().route
        val arrives = route.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE }
        assertEquals(2, arrives) // the stop and the destination, not the gateway
        assertEquals(jaipur.lon, route.geometry.last().lng, 1e-9)
        assertTrue(route.geometry.any { it.lng == stop.lon && it.lat == stop.lat })
    }

    @Test
    fun withoutGatewaysTheAnswerAsksForAnUpdate() {
        val legs = FakeLegs(standardRoads)
        val none = CrossRegionRouter({ RegionGateways.UNKNOWN }, legs).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, jaipur), null)
        assertEquals(CrossGap.NEEDS_UPDATE, (none as CrossResult.Failed).gap)
    }

    @Test
    fun aTripWithOneEndOutsideEveryRegionHasNoGapMessage() {
        val legs = FakeLegs(standardRoads)
        val none = router(legs).route(listOf(delhiRegion, rajasthanRegion), listOf(delhi, LngLat(88.0, 22.0)), null)
        assertEquals(CrossGap.NO_END, (none as CrossResult.Failed).gap)
    }

    @Test
    fun aSingleRegionRoutesPairsItHolds() {
        val legs = FakeLegs(mapOf("rajasthan" to rajasthanBox))
        val a = LngLat(75.0, 26.0)
        val result = router(legs).route(listOf(rajasthanRegion), listOf(a, jaipur), null)
        assertTrue(result is CrossResult.Routes)
        assertEquals(1, legs.calls.size)
    }

    // ---- The request edits -----------------------------------------------------------------

    private val body = """{"costing":"auto","alternates":2,"locations":[{"lat":28.6,"lon":77.2,"heading":10,"heading_tolerance":45},{"lat":26.9,"lon":75.8,"type":"break"}]}"""

    @Test
    fun partRequestsAskForOneRouteAndFaceTheGatewayDirection() {
        val patched = JSONObject(LegRequest.patch(body, startHeading = null, endHeading = 225.4))
        assertEquals(0, patched.getInt("alternates"))
        val locations = patched.getJSONArray("locations")
        // The start keeps what Ferrostar wrote (the person's own course) when no heading is given.
        assertEquals(10, locations.getJSONObject(0).getInt("heading"))
        assertEquals(225, locations.getJSONObject(1).getInt("heading"))
        assertEquals(LegRequest.HEADING_TOLERANCE, locations.getJSONObject(1).getInt("heading_tolerance"))
    }

    @Test
    fun aStartHeadingReplacesTheOneInTheBodyAndIsWrappedInto0To359() {
        val locations = JSONObject(LegRequest.patch(body, startHeading = -45.0, endHeading = null, alternates = null)).getJSONArray("locations")
        assertEquals(315, locations.getJSONObject(0).getInt("heading"))
        assertFalse(locations.getJSONObject(1).has("heading"))
        assertEquals(2, JSONObject(LegRequest.patch(body, null, null, alternates = null)).getInt("alternates"))
    }

    @Test
    fun aBodyWithoutLocationsIsKept() {
        assertEquals("auto", JSONObject(LegRequest.patch("""{"costing":"auto"}""", 10.0, 20.0)).getString("costing"))
    }

}
