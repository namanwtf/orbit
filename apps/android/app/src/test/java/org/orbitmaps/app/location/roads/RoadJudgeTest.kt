package org.orbitmaps.app.location.roads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.roads.RoadScenes.CROSSING
import org.orbitmaps.app.location.roads.RoadScenes.FLYOVER_NORTH
import org.orbitmaps.app.location.roads.RoadScenes.MAIN
import org.orbitmaps.app.location.roads.RoadScenes.MAIN_TO_SERVICE
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE
import org.orbitmaps.app.location.roads.RoadScenes.SERVICE_W
import org.orbitmaps.app.location.roads.RoadScenes.at
import org.orbitmaps.app.location.roads.RoadScenes.drive
import org.orbitmaps.app.location.roads.RoadScenes.north

class RoadJudgeTest {
    private fun judge(route: List<org.orbitmaps.app.geo.LngLat>?, leave: Double = RoadJudge.LEAVE_ROUTE) =
        RoadJudge(leaveRoute = leave).also { j -> route?.let { j.setRoute(RoadScenes.route(it)) } }

    @Test
    fun withOnlyTheRouteTheCarIsOnIt() {
        val j = judge(MAIN)
        for ((fix, _) in drive(MAIN, 100.0, 1_000.0)) assertTrue(j.onFix(fix)!!.onRoute)
        assertNull(RoadJudge().onFix(Fix(at(0.0, 0.0), 0)))
    }

    @Test
    fun takingTheSlipRoadMovesTheCarOntoTheServiceRoad() {
        val j = judge(MAIN)
        val fixes = drive(MAIN_TO_SERVICE, 1_100.0, 1_900.0, noiseM = 8.0, accuracyM = 8.0)
        var offered = false
        var chosenAt: Double? = null
        for ((fix, real) in fixes) {
            if (!offered && north(real) > 1_020) {
                j.offer(RoadScenes.path("m", MAIN_TO_SERVICE))
                offered = true
            }
            val v = j.onFix(fix)!!
            if (!v.onRoute && chosenAt == null) chosenAt = north(real)
            if (north(real) < 1_000) assertTrue(v.onRoute)
        }
        assertNotNull(chosenAt)
        assertTrue("chosen at $chosenAt", chosenAt!! < 1_200)
        val v = j.onFix(fixes.last().first)!!
        assertFalse(v.onRoute)
        assertEquals(-SERVICE_W, v.routeApartM!!, 3.0)
    }

    @Test
    fun aRoadNeverJoinedNeedsOverwhelmingEvidence() {
        // The service road offered while the car drives along the main road between the two:
        // they were never together in the window, so the car does not jump across.
        val j = judge(MAIN)
        j.offer(RoadScenes.path("s", SERVICE))
        for ((fix, _) in drive(MAIN, 600.0, 2_000.0, biasEastM = SERVICE_W * 0.6)) assertTrue(j.onFix(fix)!!.onRoute)
        // Really on the service road for a long while with good fixes: taken in the end.
        val k = judge(MAIN)
        k.offer(RoadScenes.path("s", SERVICE))
        val verdicts = drive(SERVICE, 600.0, 1_200.0, noiseM = 4.0, accuracyM = 5.0).map { k.onFix(it.first)!! }
        assertTrue(verdicts.take(5).all { it.onRoute })
        assertFalse(verdicts.last().onRoute)
    }

    @Test
    fun aBiasThatWasThereBeforeTheJunctionIsNotAMove() {
        // Fixes 12 m towards the service road from well before the slip road on: the slip road's path
        // fits them as well as the main road's afterwards, but they never moved sideways.
        for (seed in 1L..10L) {
            val j = judge(MAIN)
            var offered = false
            for ((fix, real) in drive(MAIN, 1_100.0, 2_400.0, seed = seed, noiseM = 6.0, accuracyM = 6.0, biasEastM = SERVICE_W * 0.6)) {
                if (!offered && north(real) > 1_050) {
                    j.offer(RoadScenes.path("m", MAIN_TO_SERVICE))
                    offered = true
                }
                assertTrue("seed $seed at ${north(real)}", j.onFix(fix)!!.onRoute)
            }
        }
    }

    @Test
    fun underAFlyoverTheCrossingRoadIsNeverTaken() {
        // Driving east along the crossing road under the northbound flyover (no junction between them).
        val j = judge(CROSSING)
        j.offer(RoadScenes.path("f", FLYOVER_NORTH))
        for ((fix, _) in drive(CROSSING, 1_200.0, 1_800.0)) assertTrue(j.onFix(fix)!!.onRoute)
        // On the flyover over the crossing road: the crossing road is never taken either.
        val k = judge(FLYOVER_NORTH)
        k.offer(RoadScenes.path("c", CROSSING))
        for ((fix, _) in drive(FLYOVER_NORTH, 1_200.0, 1_800.0)) assertTrue(k.onFix(fix)!!.onRoute)
    }

    @Test
    fun aFixStandingStillAddsNothing() {
        val j = judge(MAIN)
        val moving = drive(MAIN, 600.0, 700.0)
        moving.forEach { j.onFix(it.first) }
        val n = j.window.size
        val last = moving.last().first
        repeat(30) { i -> j.onFix(last.copy(timeMs = last.timeMs + (i + 1) * 1000, speedMps = 0.2, position = at(-15.0, 610.0))) }
        assertEquals(n, j.window.size)
    }

    @Test
    fun theWindowIsBoundedByFixesAndTime() {
        val j = judge(MAIN)
        drive(MAIN, 600.0, 1_600.0, speedMps = 10.0).forEach { j.onFix(it.first) }
        assertEquals(RoadJudge.WINDOW_FIXES, j.window.size)
        val k = RoadJudge(maxFixes = 100, maxAgeMs = 10_000).also { it.setRoute(RoadScenes.route(MAIN)) }
        drive(MAIN, 600.0, 1_600.0, speedMps = 10.0).forEach { k.onFix(it.first) }
        assertEquals(11, k.window.size)
    }

    @Test
    fun anOfferOfTheRouteItselfConfirmsIt() {
        val j = judge(MAIN)
        drive(MAIN, 600.0, 800.0).forEach { j.onFix(it.first) }
        val o = j.offer(RoadScenes.path("m", RoadScenes.line(0.0 to 0.0, 0.0 to 900.0)))
        assertTrue(o.agrees)
        assertFalse(o.added)
        assertTrue(j.others.isEmpty())
        // Another road is added, and offered again it refreshes the same candidate.
        val s1 = j.offer(RoadScenes.path("s", RoadScenes.line(SERVICE_W to 0.0, SERVICE_W to 900.0)))
        assertTrue(s1.added)
        assertFalse(s1.agrees)
        val s2 = j.offer(RoadScenes.path("s", RoadScenes.line(SERVICE_W to 0.0, SERVICE_W to 1_000.0)))
        assertFalse(s2.added)
        assertEquals(s1.id, s2.id)
        assertEquals(1, j.others.size)
    }

    @Test
    fun atMostAFewCandidatesAreKept() {
        val j = judge(MAIN)
        drive(MAIN, 600.0, 800.0).forEach { j.onFix(it.first) }
        for (k in 1..6) j.offer(RoadScenes.path("s$k", RoadScenes.line(-10.0 * k to 0.0, -10.0 * k to 1_000.0)))
        assertEquals(RoadJudge.MAX_PATHS, j.others.size)
    }

    @Test
    fun withoutARouteTheFirstMatchIsTheRoadAndContinuityHoldsIt() {
        // A free drive: the road found first, a later match on the parallel road with no junction between
        // is not believed on a few fixes.
        val j = judge(null, leave = 0.0)
        val fixes = drive(MAIN, 600.0, 1_400.0)
        j.offer(RoadScenes.path("main", RoadScenes.line(0.0 to 0.0, 0.0 to 1_500.0)))
        var verdict: RoadJudge.Verdict? = null
        for ((i, f) in fixes.withIndex()) {
            if (i == 10) j.offer(RoadScenes.path("svc", RoadScenes.line(SERVICE_W to 200.0, SERVICE_W to 1_000.0)))
            verdict = j.onFix(f.first)
            assertEquals("main", verdict!!.path.id)
        }
        assertTrue(verdict!!.ambiguous)
        assertNull(verdict.route)
        assertNull(verdict.routeApartM)
    }

    @Test
    fun theCostWeighsDistanceCourseAndSpeed() {
        val m = Measure(0.0, 16.0, 16.0, at(0.0, 0.0), 0.0)
        val f = Fix(at(16.0, 0.0), 0, accuracyM = 8.0, speedMps = 10.0, courseDeg = 0.0, courseAccuracyDeg = 5.0)
        // (16 / 8)² / 2
        assertEquals(2.0, RoadJudge.cost(m, f, null), 1e-9)
        // An over-confident fix is taken at 8 m.
        assertEquals(2.0, RoadJudge.cost(m, f.copy(accuracyM = 3.0), null), 1e-9)
        // 12° off the road's bearing with a 6° course: (12/6)²/2 more.
        assertEquals(4.0, RoadJudge.cost(m, f.copy(courseDeg = 12.0), null), 1e-9)
        // Slow or without a course: the course says nothing.
        assertEquals(2.0, RoadJudge.cost(m, f.copy(courseDeg = 40.0, speedMps = 2.0), null), 1e-9)
        // 80 km/h on a service road.
        val svc = RoadPart(0.0, 1.0, roadClass = "service_other")
        assertEquals(2.0 + RoadJudge.FAST_ON_SLOW, RoadJudge.cost(m, f.copy(speedMps = 22.0), svc), 1e-9)
        assertEquals(2.0, RoadJudge.cost(m, f.copy(speedMps = 15.0), svc), 1e-9)
        // One stray fix never weighs more than the cap.
        assertEquals(RoadJudge.DISTANCE_CAP, RoadJudge.cost(m.copy(offsetM = 500.0), f, null), 1e-9)
        assertEquals(RoadJudge.MISS_COST, RoadJudge.cost(null, f, null), 1e-9)
    }

    @Test
    fun aNewRouteStartsAfresh() {
        val j = judge(MAIN)
        drive(MAIN, 600.0, 800.0).forEach { j.onFix(it.first) }
        j.offer(RoadScenes.path("s", SERVICE))
        val next = RoadScenes.route(SERVICE)
        j.setRoute(next)
        assertTrue(j.window.isEmpty())
        assertTrue(j.others.isEmpty())
        assertTrue(j.route === next)
    }
}
