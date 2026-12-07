package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.Positioner
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.fusion.RouteSnapper
import org.orbitmaps.app.location.fusion.Scenarios
import java.util.Random
import kotlin.math.abs

/**
 * Replays synthetic 1 Hz GPS traces (5–15 m accuracy, noise to match) through a model of
 * Ferrostar's controller ([FerrostarModel]) with the app's own pieces as NavigationEngine wires
 * them: the step catch-up before each fix, the corridor check and the reroute gate in the
 * deviation handler, the route snapper and the per-frame follow glide for the car.
 */
class DriveReplayTest {
    /** Noida (Sector 18): metres east and north of it. */
    private val origin = LngLat(77.326, 28.570)

    private fun p(e: Double, n: Double): LngLat = Scenarios.offset(origin, e, n)

    /** A polyline through metre points, a vertex every [spacing] metres (as router geometry is dense). */
    private fun line(vararg pts: Pair<Double, Double>, spacing: Double = 10.0): List<LngLat> {
        val out = ArrayList<LngLat>()
        for (i in 0 until pts.size - 1) {
            val (e0, n0) = pts[i]
            val (e1, n1) = pts[i + 1]
            val len = kotlin.math.hypot(e1 - e0, n1 - n0)
            val k = maxOf(1, (len / spacing).toInt())
            for (j in 0 until k) out += p(e0 + (e1 - e0) * j / k, n0 + (n1 - n0) * j / k)
        }
        out += p(pts.last().first, pts.last().second)
        return out
    }

    /** One fix of a trace: what the GPS says and where the car really is. */
    private class Sample(val tMs: Long, val probe: StepCatchUp.Probe, val truth: LngLat, val truthAlong: Double)

    /**
     * The car drives [path] at [speedMps], a fix every second: noise of about [accuracy] (the
     * accuracy it reports) around the true position, [bias] metres east added, a course within a
     * few degrees of the true one.
     */
    private fun drive(
        path: List<LngLat>,
        speedMps: Double,
        seed: Long = 1,
        fromM: Double = 0.0,
        toM: Double? = null,
        accuracy: (Double) -> Double = { 8.0 },
        bias: (Double) -> Double = { 0.0 },
    ): List<Sample> {
        val rnd = Random(seed)
        val cum = cumulative(path)
        val end = toM ?: cum.last()
        val out = ArrayList<Sample>()
        var s = fromM
        var t = 0L
        while (s <= end) {
            val (truth, seg) = pointAlong(path, cum, s)
            val acc = accuracy(s)
            val noisy = Scenarios.offset(truth, rnd.nextGaussian() * acc / 1.5 + bias(s), rnd.nextGaussian() * acc / 1.5)
            val course = (seg + rnd.nextGaussian() * 3 + 360) % 360
            out += Sample(t, StepCatchUp.Probe(noisy, acc, course, speedMps + rnd.nextGaussian() * 0.3), truth, s)
            s += speedMps
            t += 1_000
        }
        return out
    }

    /** NavigationEngine's per-fix wiring around [FerrostarModel]. */
    private class Drive(steps: List<List<LngLat>>, val catchUpOn: Boolean = true, val judgeOn: Boolean = true, snappedExit: Boolean = true) {
        var now = 0L
        val model = FerrostarModel(steps, snappedExit)
        val gate = RerouteGate { now }
        val catchUp = StepCatchUp()
        var reroutes = 0
        var caughtUp = 0
        /** Fixes on which the turn card said "Rerouting…" (RerouteShown.card). */
        var reroutingShown = 0
        /** Ferrostar finds the car off the route on this fix and OffRouteJudge agrees (RerouteShown.hud): drawn off the line. */
        var judgedOff = false
        /** A reroute was asked for and the car has not been back on the route since (NavigationEngine.rerouteAsked). */
        var asked = false
        /** The fix index of the first reroute asked for, -1 for none. */
        var firstRerouteAt = -1
        private var fixes = 0

        fun start(at: StepCatchUp.Probe) {
            gate.startSession()
            catchUp.reset()
            model.start(at)
        }

        fun fix(s: Sample) {
            now = s.tMs
            gate.onFix()
            if (catchUpOn) {
                val n = catchUp.onFix(model.steps, s.probe)
                caughtUp += n
                repeat(n) { model.advance() }
            }
            val before = model.steps
            model.update(s.probe)
            var rerouted = false
            when (model.deviation) {
                is FerrostarModel.Deviation.OffRoute -> {
                    val off = !judgeOn || OffRouteJudge.isOff(before, s.probe, 50.0)
                    if (off && gate.shouldReroute(true)) rerouted = true
                }
                is FerrostarModel.Deviation.OffStep -> if (gate.shouldReroute(false)) rerouted = true
                FerrostarModel.Deviation.None -> asked = false
            }
            if (rerouted) {
                reroutes++
                asked = true
                if (firstRerouteAt < 0) firstRerouteAt = fixes
            }
            // The view model's HUD for this fix: the app's judgement on Ferrostar's state after it.
            judgedOff = model.deviation is FerrostarModel.Deviation.OffRoute && (!judgeOn || OffRouteJudge.isOff(model.steps, s.probe, 50.0))
            if (RerouteShown.card(recalculating = rerouted, asked = asked, offRoute = judgedOff)) reroutingShown++
            fixes++
        }
    }

    // (a) Along a road with a parallel road 30 m east: fixes pulled towards it for a stretch.

    @Test
    fun aParallelRoadNeverReroutesAndTheStepChangesAtItsJunction() {
        for (seed in 1L..20L) {
            val road = line(0.0 to 0.0, 0.0 to 800.0, 0.0 to 1_600.0)
            // Straight on at the junction (a name change), then a turn at the far end.
            val steps = listOf(line(0.0 to 0.0, 0.0 to 800.0), line(0.0 to 800.0, 0.0 to 1_600.0), line(0.0 to 1_600.0, 300.0 to 1_600.0))
            val d = Drive(steps)
            val trace = drive(
                road, 11.0, seed, toM = 1_590.0,
                accuracy = { if (it in 300.0..600.0) 15.0 else 6.0 },
                // Multipath off the buildings along the parallel road: 25 m towards it for 300 m.
                bias = { if (it in 300.0..600.0) 25.0 else 0.0 },
            )
            d.start(trace.first().probe)
            var advancedAt: Double? = null
            for (s in trace) {
                d.fix(s)
                if (advancedAt == null && d.model.passed == 1) advancedAt = s.truthAlong
            }
            assertEquals("seed $seed: no reroute on the route", 0, d.reroutes)
            val at = advancedAt
            assertTrue("seed $seed: the step changes at its junction, not before ($at)", at != null && at >= 790.0 && at <= 860.0)
        }
    }

    // (b) A 90° turn at 15 to 40 km/h.

    private val corner = line(0.0 to 0.0, 0.0 to 400.0, 400.0 to 400.0, 400.0 to 700.0)
    private val cornerSteps = listOf(line(0.0 to 0.0, 0.0 to 400.0), line(0.0 to 400.0, 400.0 to 400.0), line(400.0 to 400.0, 400.0 to 700.0))

    @Test
    fun aRightAngleTurnAdvancesOnceJustAfterTheCornerAndNeverReroutes() {
        for (kmh in listOf(15.0, 25.0, 40.0)) for (seed in 1L..15L) {
            val d = Drive(cornerSteps)
            val trace = drive(corner, kmh / 3.6, seed, toM = 690.0, accuracy = { 5.0 + (it.toInt() % 3) * 5.0 })
            d.start(trace.first().probe)
            var advancedAt: Double? = null
            for (s in trace) {
                d.fix(s)
                if (advancedAt == null && d.model.passed >= 1) advancedAt = s.truthAlong
            }
            assertEquals("$kmh km/h seed $seed: no reroute", 0, d.reroutes)
            val at = advancedAt
            // Not before the car is in the turn (the last 20 m, inside the fixes' noise), at most ~3 fixes after it.
            assertTrue("$kmh km/h seed $seed: advanced at $at", at != null && at >= 380.0 && at <= 400.0 + 3 * kmh / 3.6 + 6)
        }
    }

    @Test
    fun theCarFollowsTheRouteThroughTheTurnAndTurnsSteadilyOneWay() {
        for (kmh in listOf(15.0, 25.0, 40.0)) for (seed in 1L..5L) {
            val speed = kmh / 3.6
            val route = RouteLine(corner, cumulative(corner))
            val snapper = RouteSnapper()
            val glide = FollowGlide()
            val d = Drive(cornerSteps)
            val trace = drive(corner, speed, seed, fromM = 250.0, toM = 600.0, accuracy = { 10.0 })
            d.start(trace.first().probe)
            val centres = ArrayList<LngLat>()
            val bearings = ArrayList<Double>()
            val cameras = ArrayList<Double>()
            for ((i, s) in trace.withIndex()) {
                d.fix(s)
                val fix = Scenarios.fix(s.probe.position, s.tMs, s.probe.accuracyM, s.probe.speedMps, s.probe.courseDeg, 5.0)
                val snap = snapper.snap(route, fix, d.model.snapped, null, d.model.deviation is FerrostarModel.Deviation.OffRoute)
                assertTrue("$kmh km/h: snapped on the route", snap != null)
                glide.onFix(
                    FollowGlide.Target(corner, route.cum, true, snap!!.along, snap.point, null, s.probe.speedMps ?: speed, 17.0, 45.0, false, 1_000),
                    s.tMs,
                )
                // 30 frames a second until the next fix.
                var t = s.tMs
                while (t < s.tMs + 1_000) {
                    glide.frame(t)?.let {
                        if (i > 0) {
                            centres += it.pose.center
                            bearings += it.puckBearing
                            cameras += it.pose.bearing
                        }
                    }
                    t += 33
                }
            }
            for (c in centres) {
                val off = route.project(c)!!.offsetM
                assertTrue("$kmh km/h seed $seed: the car stays on the route line ($off m)", off < 0.5)
            }
            for (k in 1 until bearings.size) {
                val step = angleDelta(bearings[k - 1], bearings[k])
                assertTrue("$kmh km/h seed $seed: never turns back (${bearings[k - 1]} → ${bearings[k]})", step >= -0.05)
            }
            assertTrue("no overshoot past the road's bearing", bearings.all { it <= 90.05 || it >= 359.95 })
            assertEquals("turned through the corner", 90.0, bearings.last(), 0.5)
            // The camera turns over a longer stretch than the car, but just as steadily one way.
            for (k in 1 until cameras.size) assertTrue("$kmh km/h seed $seed: the camera never turns back", angleDelta(cameras[k - 1], cameras[k]) >= -0.05)
            assertTrue("no camera overshoot", cameras.all { it <= 90.05 || it >= 359.95 })
            assertEquals(90.0, cameras.last(), 0.5)
        }
    }

    // (c) A turn driven without a good fix near it (the bug of a step stuck after a weak-GPS turn).

    @Test
    fun aWeakGpsTurnMovesGuidanceOnWithoutAReroute() {
        for (seed in 1L..10L) {
            val d = Drive(cornerSteps)
            // 40 m accuracy (or positions bridged through the outage) from 60 m before the corner to 50 m after.
            val trace = drive(corner, 10.0, seed, toM = 650.0, accuracy = { if (it in 340.0..450.0) 40.0 else 6.0 })
            d.start(trace.first().probe)
            var advancedAt: Double? = null
            for (s in trace) {
                d.fix(s)
                if (advancedAt == null && d.model.passed >= 1) advancedAt = s.truthAlong
            }
            assertEquals("seed $seed: no reroute", 0, d.reroutes)
            val at = advancedAt
            assertTrue("seed $seed: guidance moved on within three good fixes ($at)", at != null && at <= 450.0 + 3 * 10.0 + 1)
            assertTrue("seed $seed: by the step catch-up", d.caughtUp >= 1)
        }
    }

    @Test
    fun withoutTheCatchUpAWeakGpsTurnStillRecoversThroughTheRerouteGate() {
        // The earlier fix (nav/RerouteGate's off-the-step rule) still stands behind the catch-up.
        val d = Drive(cornerSteps, catchUpOn = false)
        val trace = drive(corner, 10.0, 3, toM = 650.0, accuracy = { if (it in 340.0..450.0) 40.0 else 6.0 })
        d.start(trace.first().probe)
        for (s in trace) d.fix(s)
        assertEquals(0, d.model.passed)
        assertTrue(d.reroutes >= 1)
    }

    // (d) After a reroute at 15 m/s the new route starts where the car was when it was asked for.

    /** Route B, asked 45 m back (3 s at 15 m/s): 10 m north to J, a left turn there, west 600 m, then north. */
    private val rerouteSteps = listOf(
        line(0.0 to -10.0, 0.0 to 0.0),
        line(0.0 to 0.0, -600.0 to 0.0),
        line(-600.0 to 0.0, -600.0 to 300.0),
    )

    private fun rerouteTrace(seed: Long): List<Sample> =
        // The car turned left at J already and is 35 m west of it when the new route arrives.
        drive(line(0.0 to -10.0, 0.0 to 0.0, -600.0 to 0.0, -600.0 to 300.0), 15.0, seed, fromM = 45.0, toM = 400.0, accuracy = { 7.0 })

    @Test
    fun afterARerouteTheFirstTurnIsNotStuckAtZeroMetres() {
        for (seed in 1L..10L) {
            val d = Drive(rerouteSteps)
            val trace = rerouteTrace(seed)
            d.start(trace.first().probe)
            // The new route's first maneuver is behind the car: Ferrostar alone shows it at 0 m.
            assertTrue(d.model.toNextM <= 10.5)
            val toNext = ArrayList<Double>()
            for (s in trace.drop(1)) {
                d.fix(s)
                toNext += d.model.toNextM
            }
            assertTrue("seed $seed: guidance moved on to the road driven", d.model.passed >= 1)
            assertTrue("seed $seed: within two fixes", toNext.take(2).last() > 100.0)
            // Then counts down to the next turn (give or take the fixes' noise along the road).
            assertTrue("seed $seed: then counts down $toNext", (3 until toNext.size).all { toNext[it] <= toNext[it - 1] + 15.0 })
            assertTrue("seed $seed: counts down $toNext", toNext.last() < toNext[2] - 200.0)
            assertEquals("seed $seed: no further reroute", 0, d.reroutes)
        }
    }

    @Test
    fun withoutTheCatchUpTheFirstTurnStaysAtZeroAndTheCarIsReroutedOnItsRoute() {
        val d = Drive(rerouteSteps, catchUpOn = false)
        val trace = rerouteTrace(2)
        d.start(trace.first().probe)
        val stuck = ArrayList<Double>()
        for (s in trace.drop(1).take(8)) {
            d.fix(s)
            stuck += d.model.toNextM
        }
        // The owner's "Turn left 0 m": the distance stays on the 10 m stub of the passed first step.
        assertTrue("stuck on the passed turn: $stuck", stuck.all { it <= 10.5 })
        assertEquals(0, d.model.passed)
        assertTrue("\"Rerouting…\" while on the route, and a reroute", d.reroutes >= 1)
    }

    // (e) The route on the service road 35 m beside the expressway the car is on (a reroute origin
    // matched to the wrong carriageway), joining it by a slip road 200 m on.

    private val serviceSteps = listOf(
        line(35.0 to 0.0, 35.0 to 200.0),
        line(35.0 to 200.0, 0.0 to 230.0),
        line(0.0 to 230.0, 0.0 to 2_000.0),
        line(0.0 to 2_000.0, 300.0 to 2_000.0),
    )
    private val expressway = line(0.0 to 0.0, 0.0 to 2_000.0)

    @Test
    fun onTheExpresswayBesideAServiceRouteGuidanceJoinsItWithoutRerouting() {
        for (seed in 1L..10L) {
            val d = Drive(serviceSteps)
            val trace = drive(expressway, 15.0, seed, toM = 900.0, accuracy = { 6.0 })
            d.start(trace.first().probe)
            var joinedAt: Double? = null
            for (s in trace) {
                d.fix(s)
                if (joinedAt == null && d.model.passed >= 2) joinedAt = s.truthAlong
            }
            assertEquals("seed $seed: no reroute", 0, d.reroutes)
            val at = joinedAt
            assertTrue("seed $seed: on the expressway's step soon after the slip road joins ($at)", at != null && at <= 230.0 + 4 * 15.0)
            assertTrue("seed $seed: \"Rerouting…\" never shown", d.reroutingShown == 0)
        }
    }

    @Test
    fun withoutTheCatchUpTheServiceRouteSticksAndReroutes() {
        val d = Drive(serviceSteps, catchUpOn = false)
        val trace = drive(expressway, 15.0, 4, toM = 900.0, accuracy = { 6.0 })
        d.start(trace.first().probe)
        for (s in trace) d.fix(s)
        assertEquals(0, d.model.passed)
        assertTrue(d.reroutes >= 1)
    }

    // A route out along one carriageway, a U-turn, and back along the other 20 m away.

    @Test
    fun aUTurnRouteIsNotSkippedAheadOnTheWayOut() {
        val steps = listOf(
            line(0.0 to 0.0, 0.0 to 500.0),
            line(0.0 to 500.0, 20.0 to 500.0),
            line(20.0 to 500.0, 20.0 to 0.0),
        )
        for (seed in 1L..20L) {
            val d = Drive(steps)
            val trace = drive(line(0.0 to 0.0, 0.0 to 500.0), 12.0, seed, toM = 470.0, accuracy = { 12.0 })
            d.start(trace.first().probe)
            for (s in trace) d.fix(s)
            assertEquals("seed $seed: still on the way out", 0, d.model.passed)
            assertEquals("seed $seed", 0, d.caughtUp)
            assertEquals("seed $seed", 0, d.reroutes)
        }
    }

    // Snapped exit: a noisy fix beside the road just before a turn does not move guidance on early.

    @Test
    fun aFixBesideTheRoadBeforeTheTurnDoesNotPassIt() {
        var earlyRaw = 0
        var earlySnapped = 0
        for (seed in 1L..30L) {
            for (snappedExit in listOf(false, true)) {
                val d = Drive(cornerSteps, snappedExit = snappedExit)
                // Up to 20 m before the corner.
                val trace = drive(corner, 25 / 3.6, seed, fromM = 300.0, toM = 380.0, accuracy = { 12.0 })
                d.start(trace.first().probe)
                for (s in trace) d.fix(s)
                if (d.model.passed > 0) if (snappedExit) earlySnapped++ else earlyRaw++
            }
        }
        assertEquals("snapped exit never passes the turn before it", 0, earlySnapped)
        assertTrue("the raw exit did ($earlyRaw of 30 drives)", earlyRaw > 0)
    }

    // Delhi NCR: a service road 15–40 m beside the expressway, about as far as the snap tolerance.

    /** What the screen shows for a trace: per fix on the line or not, per frame which side of half the gap the car is drawn. */
    private class Shown(val onLine: List<Boolean>, val frameSides: List<Boolean>) {
        fun lineChanges() = (1 until onLine.size).count { onLine[it] != onLine[it - 1] }
        fun sideChanges() = (1 until frameSides.size).count { frameSides[it] != frameSides[it - 1] }
    }

    /** [trace] through the drive model, the positioning pipeline (fed the app's judgement, as the view model) and the glide, 30 frames a second. */
    private fun show(path: List<LngLat>, d: Drive, trace: List<Sample>, gap: Double): Shown {
        val route = RouteLine(path, cumulative(path))
        val positioner = Positioner()
        val glide = FollowGlide()
        val onLine = ArrayList<Boolean>()
        val sides = ArrayList<Boolean>()
        d.start(trace.first().probe)
        for ((i, s) in trace.withIndex()) {
            d.fix(s)
            val fix = Scenarios.fix(s.probe.position, s.tMs, s.probe.accuracyM, s.probe.speedMps, s.probe.courseDeg, 5.0)
            val p = positioner.update(fix, route, Positioner.RouteHint(d.model.snapped, null, d.judgedOff))
            onLine += p.snapped
            glide.onFix(
                FollowGlide.Target(path, route.cum, p.snapped, p.along ?: 0.0, p.position, p.heading, p.speedMps, 17.0, 45.0, false, 1_000),
                s.tMs,
            )
            var t = s.tMs
            while (t < s.tMs + 1_000) {
                glide.frame(t)?.let { if (i > 0) sides += route.project(it.pose.center)!!.offsetM > gap / 2 }
                t += 33
            }
        }
        return Shown(onLine, sides)
    }

    private val expresswayRoute = line(0.0 to 0.0, 0.0 to 2_400.0)
    private val expresswaySteps = listOf(line(0.0 to 0.0, 0.0 to 2_400.0), line(0.0 to 2_400.0, 300.0 to 2_400.0))

    @Test
    fun alongAServiceRoadBesideTheRouteTheCarChangesSideAtMostOnce() {
        for (gap in listOf(20.0, 30.0, 40.0)) for (seed in 1L..12L) {
            // On the expressway for 300 m, across to the service road through a 120 m slip, then along it.
            val path = line(0.0 to 0.0, 0.0 to 300.0, gap to 420.0, gap to 2_200.0)
            val accuracy = Random(seed * 31)
            val trace = drive(path, 50 / 3.6, seed, accuracy = { 5.0 + accuracy.nextDouble() * 10 })
            val d = Drive(expresswaySteps)
            val shown = show(expresswayRoute, d, trace, gap)
            // Guidance keeps the car on its route (the service road runs along it): no reroute, no "Rerouting…".
            assertEquals("$gap m seed $seed: no reroute", 0, d.reroutes)
            assertEquals("$gap m seed $seed: no Rerouting", 0, d.reroutingShown)
            // On screen: onto the service road and stay there, or stay on the line; never back and forth.
            assertTrue("$gap m seed $seed: ${shown.lineChanges()} changes between the line and the fix", shown.lineChanges() <= 1)
            assertTrue("$gap m seed $seed: ${shown.sideChanges()} sideways hops", shown.sideChanges() <= 1)
        }
    }

    @Test
    fun aRealExitAt60LeavesTheLineWithinTwoFixes() {
        // The exit leaves the expressway at 600 m, curving right (radius 250 m) through 45 degrees, then straight on.
        val r = 250.0
        val arc = (0..15).map { val f = Math.toRadians(it * 3.0); r * (1 - kotlin.math.cos(f)) to 600.0 + r * kotlin.math.sin(f) }
        val (e45, n45) = arc.last()
        val exitPath = line(*(listOf(0.0 to 0.0) + arc + listOf(e45 + 500.0 to n45 + 500.0)).toTypedArray())
        val route = RouteLine(expresswayRoute, cumulative(expresswayRoute))
        for (seed in 1L..15L) {
            val accuracy = Random(seed * 17)
            val trace = drive(exitPath, 60 / 3.6, seed, fromM = 300.0, toM = 1_300.0, accuracy = { 5.0 + accuracy.nextDouble() * 10 })
            val d = Drive(expresswaySteps)
            val shown = show(expresswayRoute, d, trace, 20.0)
            // The fix the car used to leave the line on: the first one past the exit beyond the snap tolerance.
            val before = trace.indices.first { i ->
                trace[i].truthAlong > 600 && route.project(trace[i].probe.position)!!.offsetM > RouteSnapper.toleranceM(trace[i].probe.accuracyM!!)
            }
            val left = shown.onLine.indexOfFirst { !it }
            assertTrue("seed $seed: left the line at fix $left, within two of $before", left in 0..before + 2)
            assertTrue("seed $seed: and stays off it", shown.onLine.drop(left).none { it })
            // The reroute is not held back: guidance asks for one, with the car already drawn off the line.
            assertTrue("seed $seed: rerouted", d.reroutes >= 1)
            assertTrue("seed $seed: off the line (fix $left) before the reroute (fix ${d.firstRerouteAt})", left <= d.firstRerouteAt)
        }
    }

    @Test
    fun besideAStretchFerrostarCallsOffTheCardDoesNotSayRerouting() {
        // The route runs 60 m beside the road driven (a carriageway or a service road matched as the route):
        // Ferrostar finds the fixes off its 50 m, OffRouteJudge keeps the car on its route.
        val steps = listOf(line(60.0 to 0.0, 60.0 to 1_800.0), line(60.0 to 1_800.0, 400.0 to 1_800.0))
        for (seed in 1L..10L) {
            val d = Drive(steps)
            val trace = drive(line(0.0 to 0.0, 0.0 to 1_600.0), 15.0, seed, accuracy = { 6.0 })
            d.start(trace.first().probe)
            var ferrostarOff = 0
            for (s in trace) {
                d.fix(s)
                if (d.model.deviation is FerrostarModel.Deviation.OffRoute) ferrostarOff++
            }
            assertTrue("seed $seed: Ferrostar off on most fixes ($ferrostarOff of ${trace.size})", ferrostarOff > trace.size / 2)
            assertEquals("seed $seed: no reroute comes", 0, d.reroutes)
            assertEquals("seed $seed: so no Rerouting on the card", 0, d.reroutingShown)
        }
    }

    @Test
    fun theCornerTangentTurnsCentredOnTheCorner() {
        val route = RouteLine(corner, cumulative(corner))
        val glide = FollowGlide()
        val t = FollowGlide.Target(corner, route.cum, true, 0.0, corner.first(), null, 0.0, 17.0, 45.0, false, 1_000)
        assertEquals(0.0, glide.tangent(t, 380.0), 0.5)
        assertEquals(45.0, glide.tangent(t, 400.0), 1.0)
        assertEquals(90.0, glide.tangent(t, 420.0), 0.5)
        assertEquals(bearing(corner[0], corner[1]), glide.tangent(t, 100.0), 0.5)
        assertTrue(abs(glide.tangent(t, 395.0)) < 45)
    }
}
