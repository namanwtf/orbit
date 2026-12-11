package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.map.FollowFocus
import org.orbitmaps.app.location.fusion.RouteSnapper
import org.orbitmaps.app.location.fusion.Scenarios
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/**
 * The car glued to the route line through bends: 30°, 60°, 90° and 120° to the right, as one
 * sharp vertex and round a 20 m arc, at 15, 40 and 80 km/h with noisy 1 Hz fixes through the
 * Ferrostar model and the route snapper, and at the 4× simulated drive (~140 km/h) with 1 Hz and
 * 4 Hz fixes on the line. Every rendered frame of the per-frame follow, and every fix of the
 * reduced-motion follow, is checked against the polyline the map draws:
 *
 *  - the car's point (the camera target, drawn at the focal point) lies on the line;
 *  - the car points along the road at its point: the segment's bearing, except within
 *    [SMOOTH_M] of a vertex, where it lies between the road in and the road out;
 *  - its heading turns one way only through the bend and never past the road out;
 *  - the camera turns one way only too, and never past the road out.
 *
 * And a straight road whose drawn line jogs sideways by 1–3 m over 3–6 m (a shift, or out and
 * back) right where the car is: the car stays on the line and keeps pointing along the road,
 * within [JOG_DEG], instead of along the jog.
 */
class GlideOnLineTest {
    /** Amsterdam, where the drive screenshots show the bend. */
    private val origin = LngLat(4.9, 52.37)

    private fun p(e: Double, n: Double): LngLat = Scenarios.offset(origin, e, n)

    /**
     * How far from a vertex the car may still be easing round it (m): its heading's window
     * ([RouteHeading.CAR_HALF_M] each way), plus a metre for the shown point's blend.
     */
    private val SMOOTH_M = RouteHeading.CAR_HALF_M + 1.0

    /** Within this of the road's bearing away from the bends (degrees). */
    private val ALONG_DEG = 3.0

    /** Noisy traces per case. */
    private val SEEDS = 10L

    /**
     * North [inM] metres, a bend [turnDeg] to the right (one vertex, or round a [radiusM] arc in
     * 3 m chords), then [outM] metres on; straight parts have a vertex every 10 m (router shapes are dense).
     */
    private fun bend(turnDeg: Double, radiusM: Double = 0.0, inM: Double = 300.0, outM: Double = 220.0): List<LngLat> {
        val pts = ArrayList<LngLat>()
        var d = 0.0
        while (d < inM) {
            pts += p(0.0, d)
            d += 10.0
        }
        var x = 0.0
        var y = inM
        pts += p(x, y)
        if (radiusM > 0) {
            val n = ceil(radiusM * turnDeg * PI / 180 / 3.0).toInt()
            val dh = turnDeg / n
            var h = 0.0
            repeat(n) {
                val mid = (h + dh / 2) * PI / 180
                val step = 2 * radiusM * sin(dh / 2 * PI / 180)
                x += step * sin(mid)
                y += step * cos(mid)
                h += dh
                pts += p(x, y)
            }
        }
        val out = turnDeg * PI / 180
        d = 10.0
        while (d <= outM) {
            pts += p(x + d * sin(out), y + d * cos(out))
            d += 10.0
        }
        return pts
    }

    /** The drawn route line and what a frame is checked against. */
    private class Geometry(val line: List<LngLat>) {
        val cum = cumulative(line)
        val route = RouteLine(line, cum)
        val inBearing = bearing(line[0], line[1])
        val outBearing = bearing(line[line.size - 2], line.last())

        /** Distances along the line of the vertices where it turns. */
        val corners: List<Double> = (1 until line.size - 1).filter {
            abs(angleDelta(bearing(line[it - 1], line[it]), bearing(line[it], line[it + 1]))) > 0.5
        }.map { cum[it] }

        /** The bearing of the segment [s] lies on. */
        fun roadAt(s: Double): Double = pointAlong(line, cum, s.coerceIn(0.0, cum.last() - 0.01)).second

        fun nearCorner(s: Double, w: Double): Boolean = corners.any { abs(it - s) <= w }
    }

    /** Checks each rendered frame (or reduced-motion move) of one drive. */
    private interface FrameCheck {
        val frames: Int

        /** The car drawn at [center] pointing [car], the camera turned to [cam] (null: not checked). */
        fun check(center: LngLat, car: Double, cam: Double?, at: String)
    }

    /** Checks one rendered frame (or one reduced-motion move) through a bend: see the class doc. */
    private inner class Checker(val g: Geometry, val turn: Double, val label: String) : FrameCheck {
        private val dir = sign(turn)
        private var lastCar: Double? = null
        private var lastCam: Double? = null
        private var near: Double? = null
        private var lastS: Double? = null
        override var frames = 0
            private set

        override fun check(center: LngLat, car: Double, cam: Double?, at: String) {
            frames++
            val pr = g.route.project(center, near, 80.0)
            assertNotNull("$label $at: on the route", pr)
            val s = pr!!.along
            near = s
            assertTrue("$label $at: the car is on the route line (${"%.2f".format(pr.offsetM)} m off at $s m)", pr.offsetM < 0.5)
            if (!g.nearCorner(s, SMOOTH_M)) {
                val road = g.roadAt(s)
                assertTrue(
                    "$label $at: the car points along the road at $s m (car ${"%.1f".format(car)}°, road ${"%.1f".format(road)}°)",
                    abs(angleDelta(road, car)) <= ALONG_DEG,
                )
            } else {
                val before = g.roadAt(s - SMOOTH_M)
                val after = g.roadAt(s + SMOOTH_M)
                val span = angleDelta(before, after)
                val into = angleDelta(before, car)
                assertTrue(
                    "$label $at: in the bend at $s m the car lies between the road in and out (${"%.1f".format(before)}° … ${"%.1f".format(after)}°, car ${"%.1f".format(car)}°)",
                    into * dir >= -1.0 && into * dir <= abs(span) + 1.0,
                )
            }
            val fromIn = angleDelta(g.inBearing, car) * dir
            assertTrue("$label $at: no overshoot past the road out (car ${"%.1f".format(car)}°)", fromIn >= -1.0 && fromIn <= abs(turn) + 1.0)
            lastCar?.let { assertTrue("$label $at: the car turns one way only ($it → $car at $s m, from $lastS m)", angleDelta(it, car) * dir >= -0.05) }
            lastS = s
            lastCar = car
            if (cam != null) {
                val camIn = angleDelta(g.inBearing, cam) * dir
                assertTrue("$label $at: the camera does not swing past the road out ($cam)", camIn >= -1.0 && camIn <= abs(turn) + 1.0)
                lastCam?.let { assertTrue("$label $at: the camera turns one way only ($it → $cam)", angleDelta(it, cam) * dir >= -0.05) }
                lastCam = cam
            }
        }
    }

    /** One fix of a drive: the probe the GPS (or the simulator) gives, at [tMs]. */
    private class Sample(val tMs: Long, val probe: StepCatchUp.Probe)

    /** Noisy fixes every [intervalMs] at [speedMps] along [path] from [fromM] to [toM]; [accuracy] 0: exact (the simulator). */
    private fun trace(path: List<LngLat>, speedMps: Double, intervalMs: Long, fromM: Double, toM: Double, accuracy: Double, seed: Long): List<Sample> {
        val rnd = Random(seed)
        val cum = cumulative(path)
        val out = ArrayList<Sample>()
        var s = fromM
        var t = 0L
        while (s <= toM.coerceAtMost(cum.last())) {
            val (truth, seg) = pointAlong(path, cum, s)
            out += if (accuracy > 0) {
                val noisy = Scenarios.offset(truth, rnd.nextGaussian() * accuracy / 1.5, rnd.nextGaussian() * accuracy / 1.5)
                StepCatchUp.Probe(noisy, accuracy, (seg + rnd.nextGaussian() * 3 + 360) % 360, speedMps + rnd.nextGaussian() * 0.3)
            } else {
                StepCatchUp.Probe(truth, null, seg, speedMps)
            }.let { Sample(t, it) }
            s += speedMps * intervalMs / 1000.0
            t += intervalMs
        }
        return out
    }

    /** The bend as Ferrostar's steps: up to the bend, then on from it. */
    private fun steps(path: List<LngLat>, inM: Double): List<List<LngLat>> {
        val cum = cumulative(path)
        val k = cum.indexOfFirst { it >= inM - 1e-6 }
        return listOf(path.subList(0, k + 1), path.subList(k, path.size))
    }

    /**
     * Drives [g] through the Ferrostar model, the route snapper and the per-frame follow, drawing a
     * frame every [frameMs] (none during [gap], as when the app was paused or frames were skipped),
     * and checks every rendered frame.
     */
    private fun glideThrough(
        g: Geometry,
        turn: Double,
        speedMps: Double,
        intervalMs: Long,
        accuracy: Double,
        seed: Long,
        frameMs: Long,
        label: String,
        gap: LongRange? = null,
        check: FrameCheck = Checker(g, turn, label),
    ): Int {
        val model = FerrostarModel(steps(g.line, 300.0))
        val snapper = RouteSnapper()
        val glide = FollowGlide()
        val samples = trace(g.line, speedMps, intervalMs, 200.0, 420.0, accuracy, seed)
        model.start(samples.first().probe)
        var frameAt = 0L
        for ((i, s) in samples.withIndex()) {
            model.update(s.probe)
            val fix = Scenarios.fix(s.probe.position, s.tMs, s.probe.accuracyM, s.probe.speedMps, s.probe.courseDeg, 5.0)
            val snap = snapper.snap(g.route, fix, model.snapped, null, model.deviation is FerrostarModel.Deviation.OffRoute)
            assertNotNull("$label: snapped on the route", snap)
            glide.onFix(
                FollowGlide.Target(g.line, g.cum, true, snap!!.along, snap.point, null, s.probe.speedMps ?: speedMps, 17.0, 45.0, false, intervalMs.toInt()),
                s.tMs,
            )
            val next = samples.getOrNull(i + 1)?.tMs ?: (s.tMs + intervalMs)
            while (frameAt < next) {
                if (gap == null || frameAt !in gap) {
                    glide.frame(frameAt)?.let { check.check(it.pose.center, it.puckBearing, it.pose.bearing, "frame at $frameAt ms") }
                }
                frameAt += frameMs
            }
        }
        return check.frames
    }

    private val turns = listOf(30.0, 60.0, 90.0, 120.0)

    @Test
    fun everyFrameStaysOnTheLineAndAlongTheRoadThroughBendsAtTownAndMainRoadSpeeds() {
        for (turn in turns) for (radius in listOf(0.0, 20.0)) for (kmh in listOf(15.0, 40.0, 80.0)) for (seed in 1L..SEEDS) {
            val g = Geometry(bend(turn, radius))
            val label = "${turn.toInt()}° ${if (radius > 0) "round" else "sharp"} at ${kmh.toInt()} km/h seed $seed"
            val frames = glideThrough(g, turn, kmh / 3.6, 1_000, 8.0, seed, 33, label)
            assertTrue("$label: frames drawn", frames > 100)
        }
    }

    @Test
    fun everyFrameStaysOnTheLineAtTheFourTimesSimulatedDrive() {
        // ~140 km/h shown: 1 Hz fixes 39 m apart, and the simulator's own 4 Hz fixes 10 m apart.
        for (turn in turns) for (radius in listOf(0.0, 20.0)) for (interval in listOf(1_000L, 250L)) for (frameMs in listOf(33L, 50L)) {
            val g = Geometry(bend(turn, radius))
            val label = "${turn.toInt()}° ${if (radius > 0) "round" else "sharp"} at 4× (${interval} ms fixes, $frameMs ms frames)"
            glideThrough(g, turn, 39.0, interval, 0.0, 1, frameMs, label)
            // And with a GPS-like 1 Hz trace at that speed.
            if (interval == 1_000L) glideThrough(g, turn, 39.0, interval, 8.0, 2, frameMs, "$label, noisy")
        }
    }

    @Test
    fun aFrameGapBeforeABendDoesNotLeaveTheCarTurnedOffTheRoad() {
        // The app paused, or frames were skipped, for a moment just before the bend: the follow
        // catches up along the line and the car points along the road it lands on, no swing.
        for (turn in turns) for (gapMs in listOf(300L, 700L, 1_500L)) for (interval in listOf(1_000L, 250L)) {
            val g = Geometry(bend(turn))
            // The car is ~40 m before the bend 2.5 s in (from 200 m at 39 m/s, the bend at 300 m).
            val gap = 1_500L until 1_500L + gapMs
            glideThrough(g, turn, 39.0, interval, 0.0, 1, 33, "${turn.toInt()}° after a $gapMs ms gap ($interval ms fixes)", gap)
        }
    }

    // The reduced-motion follow (animations off, as on the test emulator): one camera move per fix.

    private fun routeInfo(line: List<LngLat>): RouteInfo {
        val geo = line.map { GeographicCoordinate(it.lat, it.lon) }
        val len = cumulative(line).last()
        val step = RouteStep(
            geometry = geo,
            distance = len,
            duration = len / 10,
            roadName = null,
            exits = emptyList(),
            instruction = "",
            visualInstructions = emptyList(),
            spokenInstructions = emptyList(),
            annotations = null,
            incidents = emptyList(),
            drivingSide = DrivingSide.RIGHT,
            roundaboutExitNumber = null,
        )
        return RouteInfo(Route(geometry = geo, bbox = BoundingBox(geo.first(), geo.last()), distance = len, waypoints = emptyList(), steps = listOf(step)), 0)
    }

    private fun hud(info: RouteInfo, travelled: Double, position: LngLat) = HudState(
        maneuver = Maneuver("turn"),
        distanceToNext = 400.0,
        verb = "Turn",
        target = "",
        lanes = emptyList(),
        then = null,
        road = "",
        remainingM = (info.lineLength - travelled).coerceAtLeast(0.0),
        remainingS = 100.0,
        travelled = travelled,
        routeLength = info.lineLength,
        speedLimit = null,
        position = position,
        offRoute = false,
        heading = null,
        onRouteLine = true,
        held = false,
    )

    /** Fix speeds and intervals of the reduced-motion runs: GPS-like 1 Hz, and the 4× simulated drive at 1 Hz and 4 Hz. */
    private val reducedRuns = listOf(15.0 to 1_000L, 40.0 to 1_000L, 80.0 to 1_000L, 140.0 to 1_000L, 140.0 to 250L)

    /**
     * Drives [g] through the Ferrostar model, the route snapper and the reduced-motion follow (one
     * camera move per fix) and checks every move.
     */
    private fun followThrough(g: Geometry, kmh: Double, interval: Long, seed: Long, label: String, check: FrameCheck) {
        val info = routeInfo(g.line)
        val cam = FollowCamera()
        val model = FerrostarModel(steps(g.line, 300.0))
        val snapper = RouteSnapper()
        // The simulator's 4 Hz fixes lie on the line; GPS-like ones are noisy.
        val samples = trace(g.line, kmh / 3.6, interval, 200.0, 420.0, if (interval == 250L) 0.0 else 8.0, seed)
        model.start(samples.first().probe)
        for (s in samples) {
            model.update(s.probe)
            val fix = Scenarios.fix(s.probe.position, s.tMs, s.probe.accuracyM, s.probe.speedMps, s.probe.courseDeg, 5.0)
            val snap = snapper.snap(g.route, fix, model.snapped, null, false)!!
            val move = cam.next(info, hud(info, snap.along, snap.point), kmh / 3.6, TravelMode.DRIVE) ?: continue
            // The camera eases; the car is drawn at its target and turned by (car − camera).
            check.check(move.pose.center, move.puckBearing, null, "fix at ${s.tMs} ms")
        }
        assertTrue("$label: moves made", check.frames > 5)
    }

    @Test
    fun withAnimationsOffEachFixPutsTheCarOnTheLineAlongTheRoad() {
        for (turn in turns) for (radius in listOf(0.0, 20.0)) for ((kmh, interval) in reducedRuns) for (seed in 1L..SEEDS) {
            val g = Geometry(bend(turn, radius))
            val label = "animations off, ${turn.toInt()}° ${if (radius > 0) "round" else "sharp"} at ${kmh.toInt()} km/h ($interval ms fixes) seed $seed"
            followThrough(g, kmh, interval, seed, label, Checker(g, turn, label))
        }
    }

    // A straight road whose drawn line jogs sideways for a few metres right at the car.

    /** Within this of the road's own direction on a straight whose line jogs (degrees). */
    private val JOG_DEG = 8.0

    /**
     * North for 520 m (a vertex every 10 m), but at 303 m the line steps [shiftM] metres to the
     * right over [lenM] metres and carries on there; or, [back], steps out and back within [lenM].
     */
    private fun jog(shiftM: Double, lenM: Double, back: Boolean): List<LngLat> {
        val pts = ArrayList<LngLat>()
        var d = 0.0
        while (d <= 300.0) {
            pts += p(0.0, d)
            d += 10.0
        }
        val at = 303.0
        pts += p(0.0, at)
        if (back) {
            pts += p(shiftM, at + 1.0)
            pts += p(shiftM, at + lenM - 1.0)
            pts += p(0.0, at + lenM)
        } else {
            pts += p(shiftM, at + lenM)
        }
        val x = if (back) 0.0 else shiftM
        d = 310.0
        while (d <= 520.0) {
            pts += p(x, d)
            d += 10.0
        }
        return pts
    }

    private val jogs: List<Triple<Double, Double, Boolean>> =
        listOf(1.0, 2.0, 3.0).flatMap { shift -> listOf(3.0, 6.0).flatMap { len -> listOf(false, true).map { Triple(shift, len, it) } } }

    private fun jogLabel(j: Triple<Double, Double, Boolean>) =
        "a ${j.first.toInt()} m jog ${if (j.third) "out and back" else "across"} over ${j.second.toInt()} m"

    /** Checks the car on the line and pointing along the road (north) however the line jogs. */
    private inner class JogCheck(val g: Geometry, val label: String) : FrameCheck {
        private var near: Double? = null
        override var frames = 0
            private set

        override fun check(center: LngLat, car: Double, cam: Double?, at: String) {
            frames++
            val pr = g.route.project(center, near, 80.0)
            assertNotNull("$label $at: on the route", pr)
            near = pr!!.along
            assertTrue("$label $at: the car is on the route line (${"%.2f".format(pr.offsetM)} m off at ${pr.along} m)", pr.offsetM < 0.5)
            assertTrue(
                "$label $at: the car points along the road at ${"%.1f".format(pr.along)} m, not along the jog (car ${"%.1f".format(car)}°)",
                abs(angleDelta(0.0, car)) <= JOG_DEG,
            )
            if (cam != null) assertTrue("$label $at: the map stays along the road too (camera ${"%.1f".format(cam)}°)", abs(angleDelta(0.0, cam)) <= JOG_DEG)
        }
    }

    @Test
    fun aShortJogInTheLineDoesNotTurnTheCarAcrossTheRoad() {
        // The heading itself, everywhere along the road: the jog's own segments run up to 45° off.
        for (j in jogs) {
            val g = Geometry(jog(j.first, j.second, j.third))
            var s = 0.0
            while (s <= g.cum.last()) {
                val car = RouteHeading.car(g.line, g.cum, s)
                assertTrue("${jogLabel(j)}: heading at $s m is $car°", abs(angleDelta(0.0, car)) <= JOG_DEG)
                s += 0.25
            }
        }
    }

    @Test
    fun everyFrameStaysAlongTheRoadPastAShortJogInTheLine() {
        for (j in jogs) {
            val g = Geometry(jog(j.first, j.second, j.third))
            for (kmh in listOf(15.0, 40.0, 80.0)) for (seed in 1L..SEEDS / 2) {
                val label = "${jogLabel(j)} at ${kmh.toInt()} km/h seed $seed"
                val frames = glideThrough(g, 0.0, kmh / 3.6, 1_000, 8.0, seed, 33, label, check = JogCheck(g, label))
                assertTrue("$label: frames drawn", frames > 100)
            }
            // The 4× simulated drive: its own 4 Hz fixes on the line, 1 Hz ones, and a noisy 1 Hz trace.
            for (interval in listOf(1_000L, 250L)) {
                val label = "${jogLabel(j)} at 4× ($interval ms fixes)"
                glideThrough(g, 0.0, 39.0, interval, 0.0, 1, 33, label, check = JogCheck(g, label))
            }
            glideThrough(g, 0.0, 39.0, 1_000, 8.0, 2, 33, "${jogLabel(j)} at 4×, noisy", check = JogCheck(g, "${jogLabel(j)} at 4×, noisy"))
        }
    }

    @Test
    fun withAnimationsOffEachFixStaysAlongTheRoadPastAShortJogInTheLine() {
        for (j in jogs) for ((kmh, interval) in reducedRuns) for (seed in 1L..SEEDS / 2) {
            val g = Geometry(jog(j.first, j.second, j.third))
            val label = "animations off, ${jogLabel(j)} at ${kmh.toInt()} km/h ($interval ms fixes) seed $seed"
            followThrough(g, kmh, interval, seed, label, JogCheck(g, label))
        }
    }

    @Test
    fun pickingUpFromACameraOnTheLineCarriesOnAlongItWithNothingToBlend() {
        // The app comes back to the front (or the follow starts) with the camera on the car's
        // point on the line: every frame from the first stays on the line, through the bend.
        val g = Geometry(bend(90.0))
        val glide = FollowGlide()
        val check = Checker(g, 90.0, "picked up on the line")
        fun at(s: Double) = FollowGlide.Target(g.line, g.cum, true, s, pointAlong(g.line, g.cum, s).first, null, 10.0, 17.0, 45.0, false, 1_000)
        glide.onFix(at(285.0), 0)
        // The camera sits on the line 4 m behind the fix's point (where the last move left it).
        glide.rebase(CameraPose(pointAlong(g.line, g.cum, 281.0).first, 0.0, 17.0, 45.0), 0, keepZoom = false)
        var t = 0L
        for (k in 0..4) {
            if (k > 0) glide.onFix(at(285.0 + 10 * k), t)
            val end = t + 1_000
            while (t < end) {
                glide.frame(t)?.let { check.check(it.pose.center, it.puckBearing, it.pose.bearing, "frame at $t ms") }
                t += 33
            }
        }
        assertTrue(check.frames > 100)
    }

    @Test
    fun theCameraTargetIsProjectedExactlyWhereTheCarIsDrawn() {
        // MapLibre projects the target at the centre of the padded viewport; the car is drawn at
        // FollowFocus.px. The same whole pixel for every focal fraction the drive screen uses.
        for (h in 480..3_200 step 7) {
            var f = CameraModel.MIN_FOCAL_Y.toFloat() - 0.1f
            while (f <= CameraModel.MAX_FOCAL_Y.toFloat() + 0.06f) {
                val top = FollowFocus.paddingTop(f, h)
                assertEquals("h $h focal $f", FollowFocus.px(f, h).toDouble(), FollowFocus.targetY(top, h), 1e-9)
                assertEquals("h $h focal $f: within a pixel of the fraction", (h * f).toDouble(), FollowFocus.px(f, h).toDouble(), 0.5 + 1e-3)
                f += 0.005f
            }
        }
    }

    @Test
    fun theCarPictureIsTurnedByTheRoadsAngleOnTheTiltedScreen() {
        // Flat, the ground angle is the screen angle.
        for (a in listOf(-170f, -90f, -30f, 0f, 30f, 90f, 170f)) assertEquals(a, GroundAngle.onScreen(a, 0f), 1e-3f)
        // Tilted, ahead is foreshortened: a road 45° off the camera's heading runs steeper on screen.
        assertEquals(54.7f, GroundAngle.onScreen(45f, 45f), 0.1f)
        assertEquals(63.4f, GroundAngle.onScreen(45f, 60f), 0.1f)
        assertEquals(-63.4f, GroundAngle.onScreen(-45f, 60f), 0.1f)
        // Straight ahead, square across and straight back stay where they are.
        assertEquals(0f, GroundAngle.onScreen(0f, 60f), 1e-3f)
        assertEquals(90f, GroundAngle.onScreen(90f, 60f), 1e-3f)
        assertEquals(180f, abs(GroundAngle.onScreen(180f, 60f)), 1e-3f)
        // And it turns one way as the road does.
        var prev = GroundAngle.onScreen(-179f, 55f)
        for (a in -178..179) {
            val now = GroundAngle.onScreen(a.toFloat(), 55f)
            assertTrue("$a", now > prev)
            prev = now
        }
    }

    @Test
    fun theRouteHeadingIsTheRoadsBearingAwayFromBendsAndCentredOnThem() {
        val g = Geometry(bend(90.0))
        assertEquals(0.0, RouteHeading.car(g.line, g.cum, 250.0), 1e-6)
        assertEquals(0.0, RouteHeading.car(g.line, g.cum, 300.0 - RouteHeading.CAR_HALF_M), 0.01)
        assertEquals(45.0, RouteHeading.car(g.line, g.cum, 300.0), 0.5)
        assertEquals(90.0, RouteHeading.car(g.line, g.cum, 300.0 + RouteHeading.CAR_HALF_M), 0.01)
        assertEquals(90.0, RouteHeading.car(g.line, g.cum, 350.0), 1e-6)
        // The point it is centred on is the one the map draws (geo.pointAlong).
        val out = DoubleArray(2)
        for (s in listOf(0.0, 123.4, 300.0, 301.5, g.cum.last())) {
            RouteHeading.pointAt(g.line, g.cum, s, out)
            val want = pointAlong(g.line, g.cum, s).first
            assertEquals(want.lon, out[0], 1e-12)
            assertEquals(want.lat, out[1], 1e-12)
        }
        // A U-turn's turning point, and a repeated vertex, still give a bearing of the road.
        val back = listOf(p(0.0, 0.0), p(0.0, 100.0), p(0.0, 100.0), p(0.0, 0.0))
        val bc = cumulative(back)
        assertEquals(0.0, RouteHeading.segment(back, bc, 99.0), 1e-6)
        assertEquals(180.0, RouteHeading.segment(back, bc, 100.0), 1e-6)
        assertEquals(180.0, RouteHeading.car(back, bc, 110.0), 1e-6)
    }
}
