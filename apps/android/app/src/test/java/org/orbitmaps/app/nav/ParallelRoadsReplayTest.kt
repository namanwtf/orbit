package org.orbitmaps.app.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.roads.RoadPart
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.location.roads.RoadScenes
import org.orbitmaps.app.location.roads.RoadScenes.GROUND
import org.orbitmaps.app.location.roads.RoadScenes.GROUND_TO_DECK
import org.orbitmaps.app.location.roads.RoadScenes.GROUND_W
import org.orbitmaps.app.location.roads.RoadScenes.MAIN
import org.orbitmaps.app.location.roads.RoadScenes.MAIN_SOUTH
import org.orbitmaps.app.location.roads.RoadScenes.MAIN_TO_SERVICE
import org.orbitmaps.app.location.roads.RoadScenes.MAIN_TO_SERVICE_SOUTH
import org.orbitmaps.app.location.roads.RoadScenes.NorthPart
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE_SOUTH
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE_TO_MAIN
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE_W
import org.orbitmaps.app.location.roads.RoadScenes.at
import org.orbitmaps.app.location.roads.RoadScenes.clip
import org.orbitmaps.app.location.roads.RoadScenes.distanceTo
import org.orbitmaps.app.location.roads.RoadScenes.drive
import org.orbitmaps.app.location.roads.RoadScenes.north
import org.orbitmaps.app.location.roads.RoadScenes.partsNorth

/**
 * Replays of synthetic drives through [ParallelRoads]: the road chosen, the new route asked for
 * (or not) and how soon, with GPS noise, a map matcher that answers with the road the car really
 * took (or, for the robustness cases, with the wrong one), and the new route taking over once asked.
 */
class ParallelRoadsReplayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private companion object {
        const val BESIDE = "On the road beside the route. Rerouting."
    }

    @After
    fun tearDown() = scope.cancel()

    private val mainPart = RoadPart(0.0, 0.0, name = "NH 24", roadClass = "trunk", use = "road")
    private val slipPart = RoadPart(0.0, 0.0, name = "", roadClass = "trunk", use = "ramp")
    private val servicePart = RoadPart(0.0, 0.0, name = "Service Road", roadClass = "service_other", use = "service_road")
    private val groundPart = RoadPart(0.0, 0.0, name = "Kalindi Kunj Road", roadClass = "primary", use = "road")
    private val deckPart = RoadPart(0.0, 0.0, name = "Kalindi Kunj Road", roadClass = "primary", use = "road", bridge = true)

    /** Northbound layouts: main road below 1000 m, slip 1000–1100 m, the other road above. */
    private fun mainThenService(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 1000.0, mainPart), NorthPart(1000.0, 1100.0, slipPart), NorthPart(1100.0, 3100.0, servicePart))
    private fun serviceThenMain(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 1000.0, servicePart), NorthPart(1000.0, 1100.0, slipPart), NorthPart(1100.0, 3100.0, mainPart))
    private fun allMain(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 3100.0, mainPart))
    private fun allService(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 3100.0, servicePart))

    /** Southbound: main road above 2000 m, slip 2000–1900 m, service road below. */
    private fun mainThenServiceSouth(l: RouteLine) = partsNorth(l, NorthPart(3100.0, 2000.0, mainPart), NorthPart(2000.0, 1900.0, slipPart), NorthPart(1900.0, -600.0, servicePart))

    /** The flyover layout: ground below 1000 m, ramp 1000–1150 m, deck 1150–2500 m. */
    private fun groundThenDeck(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 1000.0, groundPart), NorthPart(1000.0, 1150.0, slipPart), NorthPart(1150.0, 2500.0, deckPart), NorthPart(2500.0, 3100.0, groundPart))
    private fun allGround(l: RouteLine) = partsNorth(l, NorthPart(-600.0, 3100.0, groundPart))

    private class Replay(
        val drive: List<Pair<Fix, LngLat>>,
        val steps: List<ParallelRoads.Step>,
        val asks: List<Pair<Int, ParallelReroute.Ask>>,
        val matches: Int,
    ) {
        /** The true position (metres north) when the first new route was asked for. */
        val firstAskNorth: Double? get() = asks.firstOrNull()?.let { north(drive[it.first].second) }
    }

    /**
     * Drive [drive] navigating [route]; the matcher answers with the stretch of [answer] the trail covers
     * (described by [answerParts]); a new route asked for becomes [newRoute] of the ask, as Ferrostar's
     * replaced route would.
     */
    private fun replay(
        route: RoadPath,
        drive: List<Pair<Fix, LngLat>>,
        answer: List<LngLat>?,
        answerParts: (RouteLine) -> List<RoadPart> = { emptyList() },
        newRoute: ((ParallelReroute.Ask) -> RoadPath)? = null,
    ): Replay {
        var matches = 0
        val roads = ParallelRoads(scope) { trail ->
            matches++
            answer?.let { RoadScenes.path("match", clip(it, trail.first().position, trail.last().position), parts = answerParts) }
        }
        var current = route
        val steps = ArrayList<ParallelRoads.Step>()
        val asks = ArrayList<Pair<Int, ParallelReroute.Ask>>()
        for ((i, d) in drive.withIndex()) {
            val s = roads.onFix(d.first, current, null, busy = false)
            steps += s
            val ask = s.reroute ?: continue
            asks += i to ask
            newRoute?.let { current = it(ask) }
        }
        return Replay(drive, steps, asks, matches)
    }

    /** The road ahead of [ask] along [points] to its end, as the new route. */
    private fun routeAlong(points: List<LngLat>, parts: (RouteLine) -> List<RoadPart>): (ParallelReroute.Ask) -> RoadPath = { ask ->
        RoadScenes.route(clip(points, ask.from, points.last()), parts)
    }

    @Test
    fun theSlipRoadOntoTheServiceRoadReroutesSoonAfterIt() {
        for (seed in 1L..12L) {
            val r = replay(
                RoadScenes.route(MAIN, ::allMain),
                drive(MAIN_TO_SERVICE, 1_100.0, 2_600.0, seed = seed),
                answer = MAIN_TO_SERVICE,
                answerParts = ::mainThenService,
                newRoute = routeAlong(SERVICE, ::allService),
            )
            assertEquals("seed $seed: one new route", 1, r.asks.size)
            val at = r.firstAskNorth!!
            // Off the main road at 1000 m, on the service road from 1100 m: asked for within 12 s of reaching it.
            assertTrue("seed $seed: asked at $at m", at in 1_020.0..1_100.0 + 12 * 16.0)
            val ask = r.asks.first().second
            // From where the car is: on the slip road or the service road, never the main road behind it.
            assertTrue("seed $seed: from the road taken ${north(ask.from)} ${distanceTo(MAIN_TO_SERVICE, ask.from)}", distanceTo(MAIN_TO_SERVICE, ask.from) < 3.0 && north(ask.from) >= 1_000.0)
            // Named once the match has reached the service road; decided on the slip road, the plain words.
            assertTrue(ask.notice, ask.notice in setOf("On Service Road. Rerouting.", BESIDE))
            // Before the slip road the car was on its route at every fix.
            r.steps.forEachIndexed { i, s -> if (north(r.drive[i].second) < 1_000.0) assertTrue("seed $seed fix $i", s.verdict!!.onRoute) }
            // Between the decision and the new route the car is drawn on the road it took, not on the route.
            val drawn = r.steps[r.asks.first().first].shown!!
            assertTrue(distanceTo(MAIN_TO_SERVICE, drawn) < 3.0 && north(drawn) >= 1_000.0)
            // On the new route it stays on it.
            assertTrue(r.steps.last().verdict!!.onRoute)
        }
    }

    @Test
    fun theSlipRoadUpOntoTheMainRoadReroutesToo() {
        for (seed in 1L..8L) {
            val r = replay(
                RoadScenes.route(SERVICE, ::allService),
                drive(SERVICE_TO_MAIN, 1_100.0, 2_600.0, seed = seed),
                answer = SERVICE_TO_MAIN,
                answerParts = ::serviceThenMain,
                newRoute = routeAlong(MAIN, ::allMain),
            )
            assertEquals("seed $seed", 1, r.asks.size)
            assertTrue("seed $seed: asked at ${r.firstAskNorth}", r.firstAskNorth!! in 1_020.0..1_100.0 + 12 * 16.0)
            val from = r.asks.first().second.from
            assertTrue("seed $seed ${north(from)} ${distanceTo(SERVICE_TO_MAIN, from)}", distanceTo(SERVICE_TO_MAIN, from) < 3.0 && north(from) >= 1_000.0)
            assertTrue(r.asks.first().second.notice in setOf("On NH 24. Rerouting.", BESIDE))
        }
    }

    @Test
    fun onTheExpresswayBesideAServiceRoadRouteTheSignIsTheExpresswaysNeverTheServiceRoads() {
        // The owner's drive: routed along the service road (an estimated 50), the car takes the slip road
        // up onto the expressway (posted 100). No new route comes here, so the car stays beside its route.
        val expressway = mainPart.copy(limitKmh = 100)
        val parts: (RouteLine) -> List<RoadPart> = { l ->
            partsNorth(l, NorthPart(-600.0, 1000.0, servicePart), NorthPart(1000.0, 1100.0, slipPart), NorthPart(1100.0, 3100.0, expressway))
        }
        for (seed in 1L..8L) {
            val r = replay(RoadScenes.route(SERVICE, ::allService), drive(SERVICE_TO_MAIN, 400.0, 2_600.0, seed = seed), SERVICE_TO_MAIN, parts)
            // On the service road, before the slip road: the route's own limit.
            r.steps.forEachIndexed { i, s -> if (north(r.drive[i].second) < 1_000.0) assertNull("seed $seed fix $i", s.other) }
            val first = r.steps.indexOfFirst { it.other != null }
            assertTrue("seed $seed: settled", first >= 0)
            // Settled within 15 s of reaching the expressway, and from then on it holds: no flicker back.
            assertTrue("seed $seed: at ${north(r.drive[first].second)}", north(r.drive[first].second) in 1_000.0..1_100.0 + 15 * 16.0)
            assertTrue("seed $seed: holds", r.steps.drop(first).all { it.other != null })
            // The sign shows 100 once the car is on the expressway, never the service road's limit.
            val signs = r.steps.drop(first).map { OtherRoadLimit.of(it.other!!.part, "IN", "km/h") }
            assertEquals(SpeedLimit(100, "km/h"), signs.last().first)
            assertTrue("seed $seed: never the service road's", r.steps.drop(first).none { it.other!!.part?.roadClass == "service_other" })
            assertTrue("seed $seed: $signs", signs.all { (posted, est) -> posted != null || est?.inferred == true })
        }
    }

    @Test
    fun onTheRouteBetweenTheTwoRoadsTheSignStaysTheRoutes() {
        // GPS biased towards the service road all along, the matcher sometimes taking the fixes for it.
        for (seed in 1L..12L) {
            val r = replay(RoadScenes.route(MAIN, ::allMain), drive(MAIN, 400.0, 2_800.0, seed = seed, biasEastM = SERVICE_W / 2), SERVICE, ::allService)
            assertTrue("seed $seed", r.steps.all { it.other == null })
        }
    }

    @Test
    fun southboundTheSameHolds() {
        for (seed in 1L..8L) {
            val r = replay(
                RoadScenes.route(MAIN_SOUTH, ::allMain),
                drive(MAIN_TO_SERVICE_SOUTH, 400.0, 2_000.0, seed = seed),
                answer = MAIN_TO_SERVICE_SOUTH,
                answerParts = ::mainThenServiceSouth,
                newRoute = routeAlong(SERVICE_SOUTH, ::allService),
            )
            assertEquals("seed $seed", 1, r.asks.size)
            // Off at 2000 m going south, on the service road from 1900 m.
            assertTrue("seed $seed: asked at ${r.firstAskNorth}", r.firstAskNorth!! in 1_900.0 - 12 * 16.0..1_980.0)
            val from = r.asks.first().second.from
            assertTrue("seed $seed", distanceTo(MAIN_TO_SERVICE_SOUTH, from) < 3.0 && north(from) <= 2_000.0)
        }
    }

    @Test
    fun stayingOnTheMainRoadPastTheSlipNeverReroutes() {
        for (seed in 1L..12L) {
            // A matcher that gets it right, and one fooled into the slip road: neither moves the car.
            for (answer in listOf(MAIN, MAIN_TO_SERVICE)) {
                val r = replay(RoadScenes.route(MAIN, ::allMain), drive(MAIN, 1_100.0, 2_600.0, seed = seed), answer, if (answer === MAIN) ::allMain else ::mainThenService)
                assertTrue("seed $seed: no new route", r.asks.isEmpty())
                assertTrue("seed $seed: on the route throughout", r.steps.all { it.verdict!!.onRoute && it.shown == null })
            }
        }
    }

    @Test
    fun onTheRouteBetweenTheTwoRoadsNeverReroutes() {
        // The owner's drive: on the expressway, the fixes sitting between it and its service road
        // (biased 10 m towards it all along, ±15 m noise), the matcher sometimes taking them for the
        // service road. No "Rerouting", the car stays on its route.
        for (seed in 1L..20L) {
            for (answer in listOf(MAIN_TO_SERVICE, SERVICE, MAIN)) {
                val parts: (RouteLine) -> List<RoadPart> = when {
                    answer === SERVICE -> ::allService
                    answer === MAIN -> ::allMain
                    else -> ::mainThenService
                }
                val r = replay(
                    RoadScenes.route(MAIN, ::allMain),
                    drive(MAIN, 400.0, 2_800.0, seed = seed, biasEastM = SERVICE_W / 2),
                    answer,
                    parts,
                )
                assertTrue("seed $seed answer ${answer.size}: asked ${r.asks.size}", r.asks.isEmpty())
                assertTrue("seed $seed: on the route throughout", r.steps.all { it.verdict!!.onRoute })
            }
        }
    }

    @Test
    fun aMatchIsAskedForOnlyWhileInDoubt() {
        // On the route with good fixes (5 m), nothing beside it: not a single match.
        val quiet = replay(RoadScenes.route(MAIN, ::allMain), drive(MAIN, 400.0, 2_800.0, noiseM = 5.0, accuracyM = 5.0), answer = MAIN, answerParts = ::allMain)
        assertEquals(0, quiet.matches)
        // Taking the slip road: a few, never one per fix.
        val r = replay(RoadScenes.route(MAIN, ::allMain), drive(MAIN_TO_SERVICE, 400.0, 2_800.0), MAIN_TO_SERVICE, ::mainThenService, routeAlong(SERVICE, ::allService))
        assertTrue("${r.matches} matches", r.matches in 1..r.drive.size / 4)
    }

    @Test
    fun theRampUpTheFlyoverOffTheRouteReroutes() {
        for (seed in 1L..8L) {
            val r = replay(
                RoadScenes.route(GROUND, ::allGround),
                drive(GROUND_TO_DECK, 1_000.0, 2_900.0, speedMps = 14.0, seed = seed),
                answer = GROUND_TO_DECK,
                answerParts = ::groundThenDeck,
                newRoute = routeAlong(GROUND_TO_DECK, ::groundThenDeck),
            )
            assertEquals("seed $seed", 1, r.asks.size)
            val at = r.firstAskNorth!!
            // The ramp is 1000–1150 m, the deck 12 m from the road below: with ±15 m fixes, decided within 18 s of its top.
            assertTrue("seed $seed: asked at $at", at in 1_030.0..1_150.0 + 18 * 14.0)
            assertEquals("On the flyover. Rerouting.", r.asks.first().second.notice)
        }
    }

    @Test
    fun withGoodFixesTheFlyoverIsToldSooner() {
        for (seed in 1L..8L) {
            val r = replay(
                RoadScenes.route(GROUND, ::allGround),
                drive(GROUND_TO_DECK, 1_000.0, 2_900.0, speedMps = 14.0, seed = seed, noiseM = 5.0, accuracyM = 5.0),
                answer = GROUND_TO_DECK,
                answerParts = ::groundThenDeck,
                newRoute = routeAlong(GROUND_TO_DECK, ::groundThenDeck),
            )
            assertEquals("seed $seed", 1, r.asks.size)
            // Within 6 s of the ramp's top.
            assertTrue("seed $seed: asked at ${r.firstAskNorth}", r.firstAskNorth!! in 1_030.0..1_150.0 + 6 * 14.0)
        }
    }

    @Test
    fun stayingBelowTheFlyoverTheRouteTakesReroutes() {
        for (seed in 1L..8L) {
            val r = replay(
                RoadScenes.route(GROUND_TO_DECK, ::groundThenDeck),
                drive(GROUND, 1_000.0, 2_900.0, speedMps = 14.0, seed = seed),
                answer = GROUND,
                answerParts = ::allGround,
                newRoute = routeAlong(GROUND, ::allGround),
            )
            assertEquals("seed $seed", 1, r.asks.size)
            assertTrue("seed $seed: asked at ${r.firstAskNorth}", r.firstAskNorth!! in 1_030.0..1_150.0 + 15 * 14.0)
            assertEquals("On the road below the flyover. Rerouting.", r.asks.first().second.notice)
            assertTrue(distanceTo(GROUND, r.asks.first().second.from) < 3.0)
            assertTrue(distanceTo(GROUND_TO_DECK, r.asks.first().second.from) > 4.0)
        }
    }

    @Test
    fun onTheFlyoverAsRoutedNothingHappens() {
        for (seed in 1L..8L) {
            val r = replay(RoadScenes.route(GROUND_TO_DECK, ::groundThenDeck), drive(GROUND_TO_DECK, 1_000.0, 2_900.0, speedMps = 14.0, seed = seed), GROUND_TO_DECK, ::groundThenDeck)
            assertTrue(r.asks.isEmpty())
            assertTrue(r.steps.all { it.verdict!!.onRoute })
        }
    }

    @Test
    fun noMatchAnswerLeavesTheRouteAsItIs() {
        // Outside the downloaded regions the matcher finds nothing: the route snapping alone, as before.
        val r = replay(RoadScenes.route(MAIN, ::allMain), drive(MAIN_TO_SERVICE, 400.0, 2_000.0), answer = null)
        assertTrue(r.asks.isEmpty())
        assertTrue(r.steps.all { it.verdict!!.onRoute })
        assertTrue(r.matches in 1..6)
    }

    @Test
    fun deadReckonedFixesAreNotJudged() {
        val roads = ParallelRoads(scope) { error("no match for estimated fixes") }
        val s = roads.onFix(Fix(at(GROUND_W, 0.0), 0, 30.0, 15.0, 0.0, estimated = true), RoadScenes.route(GROUND), null, busy = false)
        assertEquals(null, s.verdict)
        assertEquals(null, s.reroute)
    }

    @Test
    fun noNewRouteWhileOneIsOnItsWay() {
        val roads = ParallelRoads(scope) { trail -> RoadScenes.path("m", clip(MAIN_TO_SERVICE, trail.first().position, trail.last().position), parts = ::mainThenService) }
        val route = RoadScenes.route(MAIN, ::allMain)
        val fixes = drive(MAIN_TO_SERVICE, 1_100.0, 2_400.0)
        // Busy (a new route on its way) until 1500 m north: nothing asked; free again, asked at once.
        val asks = fixes.map { (fix, real) -> roads.onFix(fix, route, null, busy = north(real) < 1_500.0).reroute?.let { north(real) } }.filterNotNull()
        assertEquals(1, asks.size)
        assertTrue("asked at ${asks.first()}", asks.first() in 1_500.0..1_520.0)
    }
}
