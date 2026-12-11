package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.roads.Measure
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPart
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.location.roads.RoadScenes
import org.orbitmaps.app.location.roads.RoadScenes.at

class OtherRoadLimitTest {
    private val servicePart = RoadPart(0.0, 0.0, name = "Service Road", roadClass = "service_other", use = "service_road", expectedKmh = 20.0)
    private val expresswayPosted = RoadPart(0.0, 0.0, name = "Noida-Greater Noida Expressway", roadClass = "motorway", use = "road", limitKmh = 100, expectedKmh = 89.0)
    private val expresswayUntagged = expresswayPosted.copy(limitKmh = null)

    /** The owner's drive: routed along the service road, driving on the expressway beside it. */
    private val route = RoadScenes.route(RoadScenes.SERVICE) { l -> listOf(servicePart.copy(endM = l.length)) }
    private fun expressway(part: RoadPart = expresswayPosted) = RoadScenes.path("m1", RoadScenes.MAIN) { l -> listOf(part.copy(endM = l.length)) }

    private fun verdict(
        path: RoadPath = expressway(),
        fixes: Int = 3,
        sinceMs: Long = 0,
        apart: Double? = 20.0,
        along: Double = 1_000.0,
    ) = RoadJudge.Verdict(
        path,
        Measure(along, 2.0, 2.0, at(0.0, along - 500), 0.0),
        fixes,
        sinceMs,
        Measure(along, 20.0, 20.0, at(RoadScenes.SERVICE_W, along - 500), 0.0),
        apart,
        ambiguous = true,
        routePath = route,
    )

    private fun onRoute() = verdict(path = route, apart = 0.0)

    private fun hud(posted: SpeedLimit?, estimated: SpeedLimit? = null) = HudState(
        maneuver = Maneuver("arrive"), distanceToNext = 1_000.0, verb = "Arrive", target = "", lanes = emptyList(), then = null, road = "Service Road",
        remainingM = 1_000.0, remainingS = 100.0, travelled = 0.0, routeLength = 1_000.0, speedLimit = posted,
        position = at(0.0, 0.0), offRoute = false, inferredSpeedLimit = estimated,
    )

    /** The route's sign in the screenshot: an estimated 50 for the service road. */
    private val routeHud = hud(null, SpeedLimit(50, "km/h", inferred = true))

    @Test
    fun onTheRouteTheRoutesLimit() {
        val s = OtherRoadSettle()
        assertNull(s.update(onRoute(), 10_000))
        val shown = OtherRoadLimit().hud(routeHud, routeHud, null, "IN", "km/h")
        assertSame(routeHud, shown)
        assertEquals(50, shown.shownSpeedLimit!!.value)
    }

    @Test
    fun settledOnTheExpresswayBesideTheRouteItsPostedLimitNeverTheRoutes() {
        val s = OtherRoadSettle()
        val other = s.update(verdict(), 10_000)
        assertNotNull(other)
        assertEquals("m1", other!!.pathId)
        val shown = OtherRoadLimit().hud(routeHud, routeHud, other, "IN", "km/h")
        assertEquals(SpeedLimit(100, "km/h"), shown.speedLimit)
        assertNull(shown.inferredSpeedLimit)
        assertFalse(shown.shownSpeedLimit!!.inferred)
        // The rest of the HUD is the route's.
        assertEquals("Service Road", shown.road)
    }

    @Test
    fun anUntaggedExpresswayShowsItsOwnEstimateMarkedAsOne() {
        val other = OtherRoadSettle().update(verdict(path = expressway(expresswayUntagged)), 10_000)
        val shown = OtherRoadLimit().hud(routeHud, routeHud, other, "IN", "km/h")
        assertNull(shown.speedLimit)
        val l = shown.shownSpeedLimit!!
        assertTrue(l.inferred)
        // An expressway's estimate in India, not the service road's 50.
        assertEquals(80, l.value)
        // No country to estimate in, no part described: no sign rather than the route's.
        assertNull(OtherRoadLimit().hud(routeHud, routeHud, other, null, "km/h").shownSpeedLimit)
        assertNull(OtherRoadLimit().hud(routeHud, routeHud, OtherRoad("m1", null), "IN", "km/h").shownSpeedLimit)
    }

    @Test
    fun notYetSureKeepsTheRoutesLimit() {
        // Chosen for two fixes only, for less than two seconds, or two lanes of one road apart: not settled.
        assertNull(OtherRoadSettle().update(verdict(fixes = 2), 10_000))
        assertNull(OtherRoadSettle().update(verdict(sinceMs = 9_000), 10_000))
        assertNull(OtherRoadSettle().update(verdict(apart = 6.0), 10_000))
        assertNull(OtherRoadSettle().update(verdict(apart = null), 10_000))
        val shown = OtherRoadLimit().hud(routeHud, routeHud, null, "IN", "km/h")
        assertEquals(50, shown.shownSpeedLimit!!.value)
    }

    @Test
    fun aDeckOverTheRouteSettlesByItsLevel() {
        val deck = RoadScenes.path("m2", RoadScenes.MAIN) { l -> listOf(expresswayPosted.copy(endM = l.length, bridge = true)) }
        assertNotNull(OtherRoadSettle().update(verdict(path = deck, apart = 0.0), 10_000))
    }

    @Test
    fun onceSettledItHoldsUntilTheJudgeIsBackOnTheRoute() {
        val s = OtherRoadSettle()
        assertNotNull(s.update(verdict(), 10_000))
        // The roads come closer for a fix (apart under 8 m): still on the expressway, no flicker back to 50.
        assertNotNull(s.update(verdict(apart = 5.0, fixes = 4), 11_000))
        // A dead-reckoned fix (no verdict) changes nothing.
        assertNotNull(s.update(null, 12_000))
        // The judge puts the car back on its route: the route's limit again at once.
        assertNull(s.update(onRoute(), 13_000))
        // And settling again takes the same evidence as the first time.
        assertNull(s.update(verdict(fixes = 1, sinceMs = 14_000), 14_000))
        s.update(verdict(), 20_000)
        s.reset()
        assertNull(s.update(null, 21_000))
    }

    @Test
    fun thePostedLimitInTheUnitTheSpeedIsShownIn() {
        val (posted, estimated) = OtherRoadLimit.of(expresswayPosted, "US", "mph")
        assertEquals(SpeedLimit(60, "mph"), posted)
        assertNull(estimated)
        assertEquals(null to null, OtherRoadLimit.of(null, "IN", "km/h"))
    }

    @Test
    fun nothingChangedTheSameHud() {
        val l = OtherRoadLimit()
        val other = OtherRoad("m1", expresswayPosted)
        val first = l.hud(routeHud, routeHud, other, "IN", "km/h")
        assertSame(first, l.hud(first, routeHud, other, "IN", "km/h"))
    }
}
