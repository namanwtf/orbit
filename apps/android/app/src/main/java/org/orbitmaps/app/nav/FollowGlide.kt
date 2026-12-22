package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.location.fusion.RouteLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The follow camera and the car between ~1 Hz fixes, frame by frame.
 *
 * The car is drawn at the camera's focal point, so wherever the camera centre goes the car goes,
 * and it is rotated by (its heading − the camera's bearing). Easing the camera once per fix to
 * the fix's pose made three things look like the car drifting through a turn: the centre moved
 * along the straight chord between two fixes, cutting inside the corner; the car's bearing
 * jumped to the new heading at the fix while the camera's bearing caught up over the next
 * second, so the car yawed out of line with the road and back each second; and the heading was
 * the bearing to a point 30 m ahead, so the car pointed across a corner before reaching it.
 * The ease also reached each fix more than a second after it came, so the car trailed the
 * real position by tens of metres at speed.
 *
 * Here, on the route line, the position is a distance along the route: it starts at the fix
 * and runs on at the fix's speed until the next one ([maxAheadS] at most), along the route's own
 * polyline (never straight on along a heading, which leaves the line at a bend), and the shown
 * distance closes on that within [catchUpS] without ever going backwards on jitter. The centre is
 * the route's own point at that distance, so the car stays on the drawn line through a corner.
 *
 * The car points along the road at its own point: the route's direction over a stretch centred
 * on it ([carHalfM], [RouteHeading.car]), so on a straight it is the road's bearing (a short jog
 * in the drawn line barely turns it) and at a corner it turns steadily one way from the road in
 * to the road out, centred on the corner.
 * The camera looks along a longer centred stretch ([tangentHalfM]), so the map turns a little
 * more gently than the car, which the screen turns by the difference. Both are functions of the
 * distance along the route alone, so the frame rate, a skipped frame or a catch-up never turns
 * the car off the road. Only where the route doubles back on itself (a U-turn) does the direction
 * turn round in one step; there the car and the camera swing round over [blendS] instead, the way
 * traffic turns round there ([Target.leftHandTraffic]).
 *
 * Off the route line the shown position closes on the fix carried on along its heading, and the
 * heading eases to the fix's the short way round. Joining or leaving the line, a reroute, or
 * picking up from where the user left the map ([rebase]) start from what is on screen and blend
 * away ([blendS]) instead of jumping; a camera already on the line picks up along it, with nothing
 * to blend.
 *
 * Pure and single-threaded: the screen calls [onFix] per fix and [frame] per display frame
 * while the camera follows, and stops asking for frames once [frame] returns null (nothing
 * moved: standing still), so a stopped car draws nothing. [frame] allocates only the frame it
 * returns.
 */
class FollowGlide(
    private val tangentHalfM: Double = 20.0,
    private val carHalfM: Double = RouteHeading.CAR_HALF_M,
    private val catchUpS: Double = 0.6,
    private val headingS: Double = 0.35,
    private val zoomS: Double = 0.8,
    private val blendS: Double = 0.35,
    private val maxAheadS: Double = MAX_AHEAD_S,
) {
    /** One frame: where the camera goes and which way the car points (degrees from north). */
    data class Frame(val pose: CameraPose, val puckBearing: Double)

    /** What one fix asks for. [line]/[cum]: the route geometry; [along] null or [onLine] false: off the line at [position]. */
    data class Target(
        val line: List<LngLat>,
        val cum: DoubleArray,
        val onLine: Boolean,
        val along: Double,
        val position: LngLat,
        /** Heading off the line (the heading arbiter's), null when none. */
        val heading: Double?,
        val speedMps: Double,
        val zoom: Double,
        val pitch: Double,
        /** The camera stays north-up (the compass toggle); the car still turns. */
        val northUp: Boolean,
        /** Gap to the previous fix (ms): how far ahead the position may run. */
        val intervalMs: Int,
        /** Traffic drives on the left (a U-turn turns right), null when the route does not say. */
        val leftHandTraffic: Boolean? = null,
    )

    private var target: Target? = null
    private var fixAtMs = 0L
    private var speed = 0.0

    /** The last fix's own distance along the route (not run on by [hold]), NaN off the line. */
    private var fixAlong = Double.NaN

    /**
     * The last fix put the car back along the route from the one before (RouteSnapper only does
     * that for a real move back: a U-turn, a walker turning round, two fixes that agree): the shown
     * position follows it back instead of holding where it ran on to.
     */
    private var back = false

    // What is shown.
    private var along: Double? = null

    /** Off the line: the shown point (longitude, latitude), valid while [hasPoint]. */
    private var pointLon = 0.0
    private var pointLat = 0.0
    private var hasPoint = false
    private var puck: Double? = null

    /** The camera's heading-up bearing without blends: the route's direction on the line, the car's off it. */
    private var road: Double? = null
    private var zoom = 0.0
    private var pitch = 0.0
    // The spring velocities carried between frames so zoom and pitch ease in and out (PoseSmoother.smoothDamp).
    private var zoomVel = 0.0
    private var pitchVel = 0.0
    private var lastMs: Long? = null
    private var last: Frame? = null

    /** The car's and the camera's route directions at the shown position last frame, null when there is none to compare with. */
    private var lastCar: Double? = null
    private var lastRoad: Double? = null

    // Offsets from the target pose that blend away: east/north metres, camera bearing degrees.
    private var offE = 0.0
    private var offN = 0.0
    private var offCam = 0.0
    private var offPuck = 0.0

    // The pose without blends ([base]): centre longitude, latitude, the car's heading.
    private var baseLon = 0.0
    private var baseLat = 0.0
    private var baseCar = 0.0
    private val xy = DoubleArray(2)

    /** The route line the car glides along, null off the line or before a fix ([shownAlong] is on it). */
    val shownLine: List<LngLat>? get() = target?.takeIf { it.onLine }?.line

    /**
     * How far along [shownLine] the car is drawn (metres) after the last [frame], null off the line:
     * where the driven part of the route ends (map/TrailLayers).
     */
    val shownAlong: Double? get() = if (target?.onLine == true) along else null

    /** True until a [rebase] seeds the glide from the camera on screen (a fresh follow, or after a hand on the map). */
    var needsSeed: Boolean = true
        private set

    fun reset() {
        target = null
        along = null
        hasPoint = false
        puck = null
        road = null
        lastMs = null
        last = null
        lastCar = null
        lastRoad = null
        offE = 0.0
        offN = 0.0
        offCam = 0.0
        offPuck = 0.0
        zoomVel = 0.0
        pitchVel = 0.0
        fixAlong = Double.NaN
        back = false
        needsSeed = true
    }

    /** A new fix at [nowMs] (the frame clock's time base). */
    fun onFix(t: Target, nowMs: Long) {
        val prev = target
        val shown = last?.pose?.center
        target = t
        fixAtMs = nowMs
        val sameLine = prev != null && prev.line === t.line
        back = t.onLine && sameLine && prev!!.onLine && t.along < fixAlong - BACK_EPS_M
        fixAlong = if (t.onLine) t.along else Double.NaN
        // Going back, the fix's speed is not along the route: nothing runs on ahead of it.
        speed = if (back) 0.0 else t.speedMps.coerceAtLeast(0.0)
        if (prev == null) {
            zoom = t.zoom
            pitch = t.pitch
            zoomVel = 0.0
            pitchVel = 0.0
        } else if (prev.northUp != t.northUp) {
            // The compass toggled north-up or back: the camera turns round from where it is, not in one frame.
            blendCamera(prev, t)
        }
        val newLine = prev == null || prev.line !== t.line
        if (t.onLine) {
            if (newLine || !prev!!.onLine || along == null) {
                // Joining the line (or a new route): start at the fix, blending from what is on screen.
                along = t.along
                if (shown != null) {
                    pointOn(t, t.along)
                    val (e, n) = metres(LngLat(xy[0], xy[1]), shown)
                    offE = e
                    offN = n
                }
                puck?.let { offPuck = angleDelta(heading(t, t.along), it) }
                road?.let { r -> if (!t.northUp) offCam += angleDelta(tangent(t, t.along), r) }
                road = null
                lastCar = null
                lastRoad = null
            }
        } else if (prev == null || prev.onLine || !hasPoint) {
            // Leaving the line: carry on from what is on screen.
            val from = shown ?: t.position
            pointLon = from.lon
            pointLat = from.lat
            hasPoint = true
            offE = 0.0
            offN = 0.0
            // Off the line the camera turns with the car: from the route's direction it was on, blended.
            val r = road
            val p = puck
            if (r != null && p != null && !t.northUp) offCam += angleDelta(p, r)
            road = null
            along = null
            lastCar = null
            lastRoad = null
        }
    }

    /**
     * The compass toggled north-up ([on]) or back to heading-up while gliding: the camera turns
     * round from the bearing on screen, as a fix asking for it would ([onFix]). False when there is
     * no fix to glide from yet (the caller turns the camera itself).
     */
    fun setNorthUp(on: Boolean): Boolean {
        val t = target ?: return false
        if (t.northUp != on) {
            val next = t.copy(northUp = on)
            blendCamera(t, next)
            target = next
        }
        return true
    }

    /** From [from]'s camera bearing to [to]'s, blended away ([offCam]) so the shown bearing does not jump. */
    private fun blendCamera(from: Target, to: Target) {
        val r = road ?: puck ?: return
        offCam = angleDelta(cameraBearing(to, r), PoseSmoother.norm(cameraBearing(from, r) + offCam))
    }

    /** Standing still from now on (the stationary deadband holds the car): the position stops where it is heading. */
    fun hold(nowMs: Long) {
        val t = target ?: return
        target = if (t.onLine) {
            t.copy(along = aheadAlong(t, nowMs))
        } else {
            aheadPoint(t, nowMs)
            t.copy(position = LngLat(xy[0], xy[1]))
        }
        fixAtMs = nowMs
        speed = 0.0
    }

    /**
     * Take what the camera shows now as the starting point: the follow starts or resumes (after a
     * pan, the overview, a pinch, the app back in front) from [live] and glides on from there. A
     * camera already on the route line (within [REBASE_ON_LINE_M]) carries on along the line from
     * its own point, so nothing blends across it; one off it blends in.
     *
     * The zoom starts from the screen's and eases to the follow zoom the last fix asked for, so a
     * follow that starts from the route preview (zoomed out to the whole trip) or the overview
     * comes down to street level at once, even with the car standing still and no new fix coming
     * (the stationary deadband holds it: FollowCamera sends nothing more). Only [keepZoom], a
     * zoom the user's hand just set (a pinch while following), is kept until the next fix brings
     * its own (FollowCamera keeps the user's zoom offset and sends it even at a stop).
     */
    fun rebase(live: CameraPose, nowMs: Long, keepZoom: Boolean) {
        val t = target ?: return
        needsSeed = false
        if (t.onLine && t.line.size >= 2) {
            val on = RouteLine(t.line, t.cum).project(live.center, along ?: t.along, REBASE_WINDOW_M)
            if (on != null && on.offsetM <= REBASE_ON_LINE_M) along = on.along
        }
        base(t, nowMs, advance = false)
        val (e, n) = metres(LngLat(baseLon, baseLat), live.center)
        if (t.onLine && hypot(e, n) <= REBASE_ON_LINE_M) {
            offE = 0.0
            offN = 0.0
        } else {
            offE = e
            offN = n
        }
        val r = road ?: baseCar
        offCam = angleDelta(cameraBearing(t, r), live.bearing)
        zoom = live.zoom
        pitch = live.pitch
        zoomVel = 0.0
        pitchVel = 0.0
        if (keepZoom) target = t.copy(zoom = live.zoom)
        if (puck == null) puck = baseCar
        lastMs = nowMs
        last = null
    }

    /** The frame for [nowMs], or null when nothing moved since the last one (or no fix yet). */
    fun frame(nowMs: Long): Frame? {
        val t = target ?: return null
        val dt = lastMs?.let { ((nowMs - it) / 1000.0).coerceIn(0.0, MAX_FRAME_S) } ?: 0.0
        lastMs = nowMs
        base(t, nowMs, advance = true, dt = dt)
        // Blends decay together.
        val k = decay(dt, blendS)
        offE *= k
        offN *= k
        offCam *= k
        offPuck *= k
        if (abs(offPuck) < 0.01) offPuck = 0.0
        if (abs(offE) < 0.01 && abs(offN) < 0.01) {
            offE = 0.0
            offN = 0.0
        }
        if (abs(offCam) < 0.01) offCam = 0.0
        // Zoom and pitch ease to the fix's with a critically-damped spring, not a first-order lag, so a
        // new fix's zoom (the speed-based baseline shifts as the car speeds up or slows) does not snap
        // the glide into motion: it carries its speed across the fix and settles without overshoot.
        val dz = PoseSmoother.smoothDamp(zoom, t.zoom, zoomVel, zoomS, dt)
        zoom = dz.value
        zoomVel = dz.velocity
        val dp = PoseSmoother.smoothDamp(pitch, t.pitch, pitchVel, zoomS, dt)
        pitch = dp.value
        pitchVel = dp.velocity
        // Snap the last sliver (and kill the velocity) so the glide reaches the target exactly and the
        // loop can stop asking for frames — a stopped car draws nothing (no idle frames, no battery cost).
        if (abs(t.zoom - zoom) < 0.0005) { zoom = t.zoom; zoomVel = 0.0 }
        if (abs(t.pitch - pitch) < 0.01) { pitch = t.pitch; pitchVel = 0.0 }
        val p = baseCar
        val lat = baseLat + offN / M_PER_DEG
        val lon = baseLon + offE / (M_PER_DEG * cos(baseLat * PI / 180))
        val cam = PoseSmoother.norm(cameraBearing(t, road ?: p) + offCam)
        val prev = last
        if (prev != null && same(prev, lon, lat, cam, p)) return null
        // On the line: the car's distance along it (a flyover's deck lifts the car there).
        val on = if (t.onLine) along ?: Double.NaN else Double.NaN
        val f = Frame(CameraPose(LngLat(lon, lat), cam, zoom, pitch, on), p)
        last = f
        return f
    }

    /**
     * The pose without blends into [baseLon], [baseLat], [baseCar]; [advance] moves the shown
     * position and headings on by [dt].
     */
    private fun base(t: Target, nowMs: Long, advance: Boolean, dt: Double = 0.0) {
        if (t.onLine) {
            val goal = aheadAlong(t, nowMs)
            var s = along ?: goal
            if (advance) {
                val err = goal - s
                if (abs(err) > JUMP_M) {
                    s = goal
                } else {
                    var v = speedNow(t, nowMs) + err / catchUpS
                    // Never backwards on jitter or an overshoot; a big step back, or a fix that went back
                    // along the route itself ([back]: a U-turn, a walker turning round), is followed.
                    if (v < 0 && err > -BACK_M && !back) v = 0.0
                    s += v * dt
                    if (err > 0 && s > goal && speedNow(t, nowMs) == 0.0) s = goal
                }
                s = s.coerceIn(0.0, t.cum.lastOrNull() ?: 0.0)
                along = s
                val car = heading(t, s)
                val r = tangent(t, s)
                // A route back along the road it came by (a U-turn) turns its direction round in one
                // step at the turning point: the car and the camera swing round over the blend instead
                // of flipping in a single frame. A bend, however sharp and however far one frame
                // moves, turns the direction by no more than the bend itself, and is followed as it is.
                lastCar?.let { before ->
                    val d = turn(before, car, t)
                    if (abs(d) > FLIP_DEG) offPuck -= d
                }
                lastRoad?.let { before ->
                    val d = turn(before, r, t)
                    if (abs(d) > FLIP_DEG && !t.northUp) offCam -= d
                }
                lastCar = car
                lastRoad = r
                puck = PoseSmoother.norm(car + offPuck)
                road = r
            }
            pointOn(t, s)
            baseLon = xy[0]
            baseLat = xy[1]
            baseCar = if (advance) puck!! else puck ?: heading(t, s)
            if (!advance && road == null) road = tangent(t, s)
            return
        }
        aheadPoint(t, nowMs)
        val goalLon = xy[0]
        val goalLat = xy[1]
        if (!hasPoint) {
            pointLon = goalLon
            pointLat = goalLat
        }
        if (advance) {
            val cosLat = cos(pointLat * PI / 180)
            val e = (goalLon - pointLon) * M_PER_DEG * cosLat
            val n = (goalLat - pointLat) * M_PER_DEG
            if (hypot(e, n) > JUMP_M) {
                pointLon = goalLon
                pointLat = goalLat
            } else {
                val v = speedNow(t, nowMs)
                val h = t.heading
                val ve = if (h != null) v * sin(h * PI / 180) else 0.0
                val vn = if (h != null) v * cos(h * PI / 180) else 0.0
                val c = (dt / catchUpS).coerceAtMost(1.0)
                val de = ve * dt * FEED_FORWARD + e * c
                val dn = vn * dt * FEED_FORWARD + n * c
                pointLon += de / (M_PER_DEG * cosLat)
                pointLat += dn / M_PER_DEG
            }
            hasPoint = true
            val h = t.heading
            val p = puck
            puck = when {
                h == null -> p ?: 0.0
                p == null -> h
                else -> PoseSmoother.norm(p + angleDelta(p, h) * (1 - decay(dt, headingS)))
            }
            road = puck
        }
        baseLon = pointLon
        baseLat = pointLat
        baseCar = puck ?: t.heading ?: 0.0
    }

    /**
     * The turn from [before] to [after] (degrees, clockwise positive). Turned right round (a route back
     * along the very same road, whose direction gives no side), the way traffic turns round there:
     * through the right where it drives on the left, through the left where it drives on the right.
     */
    private fun turn(before: Double, after: Double, t: Target): Double {
        val d = angleDelta(before, after)
        val left = t.leftHandTraffic ?: return d
        return if (abs(d) >= ROUND_DEG) (if (left) 180.0 else -180.0) else d
    }

    private fun cameraBearing(t: Target, roadBearing: Double): Double = if (t.northUp) 0.0 else roadBearing

    /** Seconds since the fix the position may still run on for. */
    private fun aheadS(t: Target, nowMs: Long): Double {
        val cap = aheadCapS(t.intervalMs, maxAheadS)
        return ((nowMs - fixAtMs) / 1000.0).coerceIn(0.0, cap)
    }

    /** The speed the target moves at now: the fix's, until the run-on time is used up. */
    private fun speedNow(t: Target, nowMs: Long): Double {
        val cap = aheadCapS(t.intervalMs, maxAheadS)
        return if ((nowMs - fixAtMs) / 1000.0 >= cap) 0.0 else speed
    }

    /** On the line, the fix run on along the route's polyline at its speed (never straight on). */
    private fun aheadAlong(t: Target, nowMs: Long): Double =
        (t.along + speed * aheadS(t, nowMs)).coerceIn(0.0, t.cum.lastOrNull() ?: 0.0)

    /** Off the line, the fix carried on along its heading, into [xy]. */
    private fun aheadPoint(t: Target, nowMs: Long) {
        val h = t.heading
        val d = if (h == null) 0.0 else speed * aheadS(t, nowMs)
        val r = (h ?: 0.0) * PI / 180
        xy[0] = t.position.lon + d * sin(r) / (M_PER_DEG * cos(t.position.lat * PI / 180))
        xy[1] = t.position.lat + d * cos(r) / M_PER_DEG
    }

    /** The route's own point at [s] (as the map draws the line) into [xy]. */
    private fun pointOn(t: Target, s: Double) = RouteHeading.pointAt(t.line, t.cum, s, xy)

    /** The camera's route direction at [s]: from [tangentHalfM] before to [tangentHalfM] after, so the map turns centred on a corner. */
    fun tangent(t: Target, s: Double): Double = RouteHeading.chord(t.line, t.cum, s, tangentHalfM)

    /** The car's heading at [s]: the road's direction at its point, over [carHalfM] each way. */
    fun heading(t: Target, s: Double): Double = RouteHeading.chord(t.line, t.cum, s, carHalfM)

    private fun same(a: Frame, lon: Double, lat: Double, cam: Double, car: Double): Boolean {
        val c = a.pose.center
        val e = (lon - c.lon) * M_PER_DEG * cos(c.lat * PI / 180)
        val n = (lat - c.lat) * M_PER_DEG
        return abs(e) < 0.01 && abs(n) < 0.01 &&
            abs(angleDelta(a.pose.bearing, cam)) < 0.01 &&
            abs(angleDelta(a.puckBearing, car)) < 0.01 &&
            abs(a.pose.zoom - zoom) < 0.0005 &&
            abs(a.pose.pitch - pitch) < 0.01
    }

    companion object {
        /** A gap this big between what is shown and where the car is: jump (a reroute far off, a long outage). */
        const val JUMP_M = 120.0

        /** Going back along the route by more than this is followed (a U-turn); less is held. */
        const val BACK_M = 25.0

        /**
         * The route's direction turning more than this from one frame to the next is the route
         * doubling back on itself (a U-turn), swung round over the blend. A bend turns the direction
         * by at most its own angle whatever one frame moves, so bends up to this are never mistaken
         * for one (a lower threshold took a sharp bend crossed in a big step, after a skipped frame
         * or at speed, for a U-turn and left the car turned off the road while it swung).
         */
        const val FLIP_DEG = 150.0

        /** A direction change this close to 180 degrees says nothing about which way round it went. */
        private const val ROUND_DEG = 175.0

        /** A fix this much behind the last one along the route has gone back ([back]); less is rounding. */
        private const val BACK_EPS_M = 0.5

        /** A camera this close to the route line when the follow picks up carries on along the line. */
        const val REBASE_ON_LINE_M = 2.0
        private const val REBASE_WINDOW_M = 200.0

        /** Whether the camera stays north-up: the compass toggle, or a mode whose map never turns (on foot). */
        fun northUp(compass: Boolean, mode: TravelMode): Boolean = compass || !mode.headingUp

        /** The position runs on for at most this many fix intervals after a fix. */
        const val MAX_AHEAD_S = 1.25

        /** Seconds after a fix [intervalMs] apart that the shown position may still run on for. */
        fun aheadCapS(intervalMs: Int, maxAheadS: Double = MAX_AHEAD_S): Double =
            maxAheadS * (intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS) / 1000.0)

        /** Longest frame step (s): a frame after a long pause does not leap. */
        private const val MAX_FRAME_S = 0.1
        private const val MIN_INTERVAL_MS = 1_000
        private const val MAX_INTERVAL_MS = 2_000

        /** Off the line the shown point moves with the car's velocity, then closes the gap. */
        private const val FEED_FORWARD = 1.0

        private fun decay(dt: Double, tau: Double): Double = if (tau <= 0) 0.0 else exp(-dt / tau)

        private const val M_PER_DEG = 6_371_008.8 * PI / 180

        /** [to] − [from] in metres east and north (flat, fine over a few hundred metres). */
        fun metres(from: LngLat, to: LngLat): Pair<Double, Double> =
            Pair((to.lon - from.lon) * M_PER_DEG * cos(from.lat * PI / 180), (to.lat - from.lat) * M_PER_DEG)

        fun shift(p: LngLat, eastM: Double, northM: Double): LngLat =
            LngLat(p.lon + eastM / (M_PER_DEG * cos(p.lat * PI / 180)), p.lat + northM / M_PER_DEG)
    }
}
