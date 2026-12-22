package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.fusion.Scenarios
import kotlin.math.hypot

class FollowGlideTest {
    private val o = LngLat(77.326, 28.570)
    private fun p(e: Double, n: Double) = Scenarios.offset(o, e, n)

    /** North 300 m, a right angle, east 300 m. */
    private val line = listOf(p(0.0, 0.0), p(0.0, 300.0), p(300.0, 300.0))
    private val cum = cumulative(line)
    private val route = RouteLine(line, cum)

    private fun on(along: Double, speed: Double, northUp: Boolean = false, l: List<LngLat> = line, c: DoubleArray = cum, leftHand: Boolean? = null) =
        FollowGlide.Target(l, c, true, along, pointAlong(l, c, along).first, null, speed, 17.0, 45.0, northUp, 1_000, leftHand)

    private fun off(at: LngLat, heading: Double, speed: Double) =
        FollowGlide.Target(line, cum, false, 0.0, at, heading, speed, 17.0, 45.0, false, 1_000)

    private fun dist(a: LngLat, b: LngLat): Double {
        val (e, n) = FollowGlide.metres(a, b)
        return hypot(e, n)
    }

    @Test
    fun theCarStaysOnTheRouteAndTurnsWithItThroughTheCorner() {
        val g = FollowGlide()
        val bearings = ArrayList<Double>()
        var t = 0L
        // 10 m/s, a fix each second, 30 frames a second.
        for (k in 0..50) {
            g.onFix(on(250.0 + k * 10.0, 10.0), t)
            val end = t + 1_000
            while (t < end) {
                g.frame(t)?.let {
                    assertTrue("on the line", route.project(it.pose.center)!!.offsetM < 0.5)
                    bearings += it.puckBearing
                }
                t += 33
            }
        }
        for (k in 1 until bearings.size) assertTrue("one way only", angleDelta(bearings[k - 1], bearings[k]) >= -1e-6)
        assertTrue("no overshoot", bearings.all { it <= 90.0 + 1e-6 || it >= 360 - 1e-6 })
        assertEquals(90.0, bearings.last(), 1e-6)
    }

    @Test
    fun betweenFixesItRunsOnAtTheCarsSpeedSoItLagsLess() {
        val g = FollowGlide()
        g.onFix(on(100.0, 10.0), 0)
        g.frame(0)
        var t = 0L
        while (t < 900) { t += 33; g.frame(t) }
        val c = g.frame(933)?.pose?.center ?: return
        // About 9 m on from the fix, not still sitting on it.
        assertEquals(109.3, route.project(c)!!.along, 1.5)
    }

    @Test
    fun aFixABitBehindDoesNotPullTheCarBack() {
        val g = FollowGlide()
        g.onFix(on(100.0, 10.0), 0)
        var t = 0L
        while (t < 1_000) { g.frame(t); t += 33 }
        val before = route.project(g.frame(t)!!.pose.center)!!.along
        // The next fix says 6 m less (jitter along the road), and the car stopped.
        g.onFix(on(before - 6.0, 0.0), t)
        var last = before
        repeat(30) {
            t += 33
            g.frame(t)?.let {
                val s = route.project(it.pose.center)!!.along
                assertTrue("never back: $s after $last", s >= last - 1e-6)
                last = s
            }
        }
    }

    @Test
    fun heldItSettlesAndStopsAskingForFrames() {
        val g = FollowGlide()
        g.onFix(on(100.0, 8.0), 0)
        var t = 0L
        while (t < 500) { g.frame(t); t += 33 }
        g.hold(t)
        var frames = 0
        repeat(200) {
            t += 33
            if (g.frame(t) != null) frames++
        }
        assertTrue(frames < 200)
        assertNull("settled", g.frame(t + 33))
    }

    @Test
    fun rebasingStartsFromTheCameraAndBlendsIntoTheFollow() {
        val g = FollowGlide()
        assertTrue(g.needsSeed)
        g.onFix(on(100.0, 0.0), 0)
        val live = CameraPose(p(30.0, 100.0), 40.0, 15.0, 0.0)
        g.rebase(live, 0, keepZoom = true)
        assertTrue(!g.needsSeed)
        val first = g.frame(0)!!
        assertTrue("starts where the camera was", dist(first.pose.center, live.center) < 0.5)
        assertEquals(40.0, first.pose.bearing, 0.5)
        var t = 0L
        var f = first
        repeat(90) { t += 33; g.frame(t)?.let { f = it } }
        assertTrue("then on the car", dist(f.pose.center, p(0.0, 100.0)) < 0.5)
        assertEquals(0.0, angleDelta(0.0, f.pose.bearing), 0.5)
        // The zoom the user's hand set is kept until the next fix asks for its own.
        assertEquals(15.0, f.pose.zoom, 0.01)
        g.onFix(on(100.0, 0.0), t)
        repeat(150) { t += 33; g.frame(t)?.let { f = it } }
        assertEquals(17.0, f.pose.zoom, 0.01)
    }

    @Test
    fun aTripStartedStandingStillComesDownFromTheRoutePreviewToStreetLevel() {
        // The trip starts from the route preview, fitted to the whole 33 km trip (about zoom 9), with
        // the car standing: one fix, then the stationary deadband holds the car and no fix follows.
        val g = FollowGlide()
        g.onFix(on(0.0, 0.0), 0)
        g.rebase(CameraPose(p(0.0, 0.0), 0.0, 9.2, 0.0), 0, keepZoom = false)
        g.hold(0)
        var t = 0L
        var f = g.frame(0)!!
        assertEquals("starts from the zoom on screen, no jump", 9.2, f.pose.zoom, 0.01)
        repeat(300) { t += 33; g.frame(t)?.let { f = it } }
        assertEquals("the follow zoom, without a second fix", 17.0, f.pose.zoom, 0.01)
        assertEquals(45.0, f.pose.pitch, 0.01)
        // Then it settles: no frames while the car stands.
        assertNull(g.frame(t + 33))
    }

    @Test
    fun theZoomEasesInAndOutInsteadOfSteppingToFullSpeed() {
        // Start zoomed out (11), the fix asks for the follow zoom (17), the car standing: only the
        // zoom (and pitch) glide. A first-order lag would jump to full speed on the first frame; the
        // critically-damped spring eases in, builds up, and settles — without overshoot.
        val g = FollowGlide()
        g.onFix(on(0.0, 0.0), 0)
        g.rebase(CameraPose(p(0.0, 0.0), 0.0, 11.0, 0.0), 0, keepZoom = false)
        g.hold(0)
        var t = 0L
        val zooms = ArrayList<Double>()
        repeat(200) {
            g.frame(t)?.let { zooms += it.pose.zoom }
            t += 33
        }
        for (k in 1 until zooms.size) assertTrue("monotone up: ${zooms[k - 1]} -> ${zooms[k]}", zooms[k] >= zooms[k - 1] - 1e-9)
        assertTrue("no overshoot past the follow zoom", zooms.all { it <= 17.0 + 1e-9 })
        assertEquals("reaches the follow zoom", 17.0, zooms.last(), 0.01)
        // Ease-in: the step speeds up after the first moving frame rather than being largest at once.
        val steps = (1 until zooms.size).map { zooms[it] - zooms[it - 1] }.filter { it > 1e-6 }
        assertTrue("eases in (not a lag's instant full speed)", steps.size > 3 && steps[2] > steps[0])
        // And it settles: once at the follow zoom the glide stops asking for frames.
        assertNull(g.frame(t + 33))
    }

    @Test
    fun backFromTheOverviewAtAStopItZoomsBackIn() {
        // Following, then the overview (the follow resets), then back to following at a red light.
        val g = FollowGlide()
        g.onFix(on(100.0, 10.0), 0)
        var t = 0L
        repeat(30) { t += 33; g.frame(t) }
        g.reset()
        assertTrue(g.needsSeed)
        g.onFix(on(120.0, 0.0), t)
        g.rebase(CameraPose(p(0.0, 120.0), 0.0, 11.0, 0.0), t, keepZoom = false)
        g.hold(t)
        var f = g.frame(t)!!
        repeat(300) { t += 33; g.frame(t)?.let { f = it } }
        assertEquals(17.0, f.pose.zoom, 0.01)
    }

    @Test
    fun aNewRouteBlendsFromWhatIsShownAndAFarOneJumps() {
        val g = FollowGlide()
        g.onFix(on(100.0, 0.0), 0)
        var t = 0L
        repeat(30) { g.frame(t); t += 33 }
        // A reroute: a new route starting 20 m east of the car's road.
        val l2 = listOf(p(20.0, 90.0), p(20.0, 600.0))
        val c2 = cumulative(l2)
        g.onFix(on(10.0, 0.0, l = l2, c = c2), t)
        val f = g.frame(t)!!
        assertTrue("no jump on a reroute", dist(f.pose.center, p(0.0, 100.0)) < 3.0)
        var last = f
        repeat(90) { t += 33; g.frame(t)?.let { last = it } }
        assertTrue("then on the new route", dist(last.pose.center, p(20.0, 100.0)) < 0.5)
        // Far ahead on the same route (a long outage): jumps there.
        g.onFix(on(400.0, 0.0, l = l2, c = c2), t + 3_000)
        val j = g.frame(t + 3_033)!!
        assertTrue(dist(j.pose.center, p(20.0, 490.0)) < 1.0)
    }

    @Test
    fun offTheRouteItFollowsTheFixAndTheCourse() {
        val g = FollowGlide()
        g.onFix(off(p(100.0, 100.0), 90.0, 10.0), 0)
        var t = 0L
        var f: FollowGlide.Frame? = null
        while (t <= 1_000) { g.frame(t)?.let { f = it }; t += 33 }
        assertNotNull(f)
        assertEquals(90.0, f!!.puckBearing, 0.5)
        val (e, n) = FollowGlide.metres(p(100.0, 100.0), f!!.pose.center)
        assertTrue("ran on east about 10 m ($e, $n)", e in 7.0..13.0 && kotlin.math.abs(n) < 1.0)
    }

    @Test
    fun northUpKeepsTheCameraNorthAndTurnsOnlyTheCar() {
        val g = FollowGlide()
        g.onFix(on(305.0, 0.0, northUp = true), 0)
        val f = g.frame(0)!!
        assertEquals(0.0, f.pose.bearing, 1e-9)
        assertTrue(f.puckBearing > 45.0)
    }

    @Test
    fun aUTurnRouteTurnsTheCarRoundInsteadOfFlippingInOneFrame() {
        // Out 300 m north and back along the very same road (a U-turn at its end).
        val l = listOf(p(0.0, 0.0), p(0.0, 300.0), p(0.0, 0.0))
        val c = cumulative(l)
        val g = FollowGlide()
        var t = 0L
        var prev: FollowGlide.Frame? = null
        var worst = 0.0
        var worstCam = 0.0
        var last: FollowGlide.Frame? = null
        // 10 m/s through the turning point, a fix a second, 30 frames a second.
        for (k in 0..12) {
            g.onFix(on(250.0 + k * 10.0, 10.0, l = l, c = c), t)
            val end = t + 1_000
            while (t < end) {
                g.frame(t)?.let { f ->
                    prev?.let {
                        worst = maxOf(worst, kotlin.math.abs(angleDelta(it.puckBearing, f.puckBearing)))
                        worstCam = maxOf(worstCam, kotlin.math.abs(angleDelta(it.pose.bearing, f.pose.bearing)))
                    }
                    prev = f
                    last = f
                }
                t += 33
            }
        }
        assertTrue("no flip in one frame: $worst", worst < 30.0)
        assertTrue("the camera swings round too: $worstCam", worstCam < 30.0)
        assertEquals("then heading back south", 0.0, angleDelta(180.0, last!!.puckBearing), 1.0)
        assertEquals("and the camera with it", 0.0, angleDelta(180.0, last!!.pose.bearing), 1.0)
    }

    /** The car's bearings, frame by frame, through a U-turn back along the very same road. */
    private fun uTurnBearings(leftHand: Boolean?): List<Double> {
        val l = listOf(p(0.0, 0.0), p(0.0, 300.0), p(0.0, 0.0))
        val c = cumulative(l)
        val g = FollowGlide()
        var t = 0L
        val out = ArrayList<Double>()
        for (k in 0..12) {
            g.onFix(on(250.0 + k * 10.0, 10.0, l = l, c = c, leftHand = leftHand), t)
            val end = t + 1_000
            while (t < end) {
                g.frame(t)?.let { out += it.puckBearing }
                t += 33
            }
        }
        return out
    }

    @Test
    fun aUTurnSwingsRoundTheWayTrafficTurnsRound() {
        // Driving on the left (India), a U-turn turns right: north, through east, to south.
        val left = uTurnBearings(leftHand = true)
        assertTrue("through east", left.any { it in 45.0..135.0 })
        assertTrue("never through west", left.none { it in 225.0..315.0 })
        // Driving on the right it turns left: through west.
        val right = uTurnBearings(leftHand = false)
        assertTrue("through west", right.any { it in 225.0..315.0 })
        assertTrue("never through east", right.none { it in 45.0..135.0 })
    }

    @Test
    fun walkingBackAlongTheRouteIsFollowedNotHeldAhead() {
        val l = listOf(p(0.0, 0.0), p(0.0, 600.0))
        val c = cumulative(l)
        val g = FollowGlide()
        var t = 0L
        var shown: FollowGlide.Frame? = null
        fun run(ms: Long) {
            val end = t + ms
            while (t < end) {
                g.frame(t)?.let { shown = it }
                t += 33
            }
        }
        g.onFix(on(200.0, 1.4, northUp = true, l = l, c = c), t)
        run(1_000)
        // Turned round: the walker is shown 8 m back along the route, then 16 m back (RouteSnapper on foot).
        g.onFix(on(192.0, 1.4, northUp = true, l = l, c = c), t)
        run(1_000)
        g.onFix(on(184.0, 1.4, northUp = true, l = l, c = c), t)
        run(2_000)
        val s = route(l, c).project(shown!!.pose.center)!!.along
        assertEquals("on the walker, not left ahead of them", 184.0, s, 2.0)
    }

    @Test
    fun aCarMovingOffAfterAStopDoesNotEaseBack() {
        val g = FollowGlide()
        var t = 0L
        var shown: FollowGlide.Frame? = null
        g.onFix(on(100.0, 5.0), t)
        while (t < 1_500) {
            g.frame(t)?.let { shown = it }
            t += 33
        }
        g.hold(t)
        while (t < 3_000) {
            g.frame(t)?.let { shown = it }
            t += 33
        }
        var last = route.project(shown!!.pose.center)!!.along
        assertTrue("ran on past the fix before the stop: $last", last > 103.0)
        // Moving off: the fix is on from the last one, though behind where the glide ran on to.
        g.onFix(on(103.0, 2.0), t)
        repeat(60) {
            t += 33
            g.frame(t)?.let {
                val s = route.project(it.pose.center)!!.along
                assertTrue("never back: $s after $last", s >= last - 1e-6)
                last = s
            }
        }
    }

    @Test
    fun aSharpCornerIsNotTakenForAUTurn() {
        // A hairpin (150 degrees within 20 m) at speed still turns with the road, centred on it.
        val l = listOf(p(0.0, 0.0), p(0.0, 300.0), p(10.0, 300.0 - 17.3), p(160.0, 300.0 - 277.1))
        val c = cumulative(l)
        val g = FollowGlide()
        var t = 0L
        var f: FollowGlide.Frame? = null
        var worst = 0.0
        for (k in 0..12) {
            g.onFix(on(260.0 + k * 15.0, 15.0, l = l, c = c), t)
            val end = t + 1_000
            while (t < end) {
                g.frame(t)?.let { n ->
                    f?.let { worst = maxOf(worst, kotlin.math.abs(angleDelta(it.puckBearing, n.puckBearing))) }
                    val s = route(l, c).project(n.pose.center)!!.along
                    assertEquals("along the road at $s", 0.0, angleDelta(g.heading(on(s, 0.0, l = l, c = c), s), n.puckBearing), 1.0)
                    f = n
                }
                t += 33
            }
        }
        assertTrue(worst < FollowGlide.FLIP_DEG)
    }

    @Test
    fun theCompassTurnsTheCameraRoundSmoothlyAndTheCarStaysOnTheRoad() {
        val g = FollowGlide()
        var t = 0L
        // Heading east on the second leg, heading-up.
        g.onFix(on(400.0, 0.0), t)
        var f = g.frame(t)!!
        assertEquals(90.0, f.pose.bearing, 1e-6)
        // The compass: north-up, with the car standing (no fix comes to carry it).
        assertTrue(g.setNorthUp(true))
        t += 33
        f = g.frame(t)!!
        assertTrue("turns from where it is, not in one frame: ${f.pose.bearing}", f.pose.bearing in 60.0..90.0)
        var steps = 0
        var prev = f.pose.bearing
        while (true) {
            t += 33
            val next = g.frame(t) ?: break
            assertTrue("smooth: $prev -> ${next.pose.bearing}", kotlin.math.abs(angleDelta(prev, next.pose.bearing)) < 15.0)
            prev = next.pose.bearing
            assertEquals(90.0, next.puckBearing, 1e-6)
            steps++
            assertTrue("settles", steps < 400)
        }
        assertEquals(0.0, angleDelta(0.0, prev), 0.5)
        // A fix that asks for heading-up again (the toggle seen on the next fix) blends back as well.
        g.onFix(on(400.0, 0.0, northUp = false), t)
        t += 33
        f = g.frame(t)!!
        assertTrue("back round smoothly: ${f.pose.bearing}", angleDelta(0.0, f.pose.bearing) in 0.0..30.0)
    }

    @Test
    fun theCompassWithNothingToFollowYetIsLeftToTheCaller() {
        assertTrue(!FollowGlide().setNorthUp(true))
    }

    @Test
    fun onFootTheCameraStaysNorthUp() {
        assertTrue(FollowGlide.northUp(compass = false, mode = TravelMode.WALK))
        assertTrue(!FollowGlide.northUp(compass = false, mode = TravelMode.DRIVE))
        assertTrue(!FollowGlide.northUp(compass = false, mode = TravelMode.BIKE))
        assertTrue(FollowGlide.northUp(compass = true, mode = TravelMode.DRIVE))
    }

    private fun route(l: List<LngLat>, c: DoubleArray) = RouteLine(l, c)
}
