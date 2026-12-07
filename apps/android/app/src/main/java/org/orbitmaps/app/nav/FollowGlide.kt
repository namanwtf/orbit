package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong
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
 * and it is rotated by (its bearing − the camera's bearing). Easing the camera once per fix to
 * the fix's pose made three things look like the car drifting through a turn: the centre moved
 * along the straight chord between two fixes, cutting inside the corner; the car's bearing
 * jumped to the new heading at the fix while the camera's bearing caught up over the next
 * second, so the car yawed out of line with the road and back each second; and the heading was
 * the bearing to a point 30 m ahead, so the car pointed across a corner before reaching it.
 * The ease also reached each fix more than a second after it came, so the car trailed the
 * real position by tens of metres at speed.
 *
 * Here, on the route line, the position is a distance along the route: it starts at the fix
 * and runs on at the fix's speed until the next one ([maxAheadS] at most), and the shown
 * distance closes on that within [catchUpS] without ever going backwards on jitter. The centre is
 * the route's own point at that distance, so the car stays on the route's geometry through a
 * corner, and the car and the camera share one bearing, the route's direction there over a
 * short centred stretch ([tangentHalfM] each way): it turns through the corner centred on it,
 * steadily one way, and the car never points off the road it sits on. Off the route line the
 * shown position closes on the fix carried on along its heading, and the bearing eases to the
 * heading the short way round. Joining or leaving the line, a reroute, or picking up from
 * where the user left the map ([rebase]) start from what is on screen and blend away
 * ([blendS]) instead of jumping.
 *
 * Pure and single-threaded: the screen calls [onFix] per fix and [frame] per display frame
 * while the camera follows, and stops asking for frames once [frame] returns null (nothing
 * moved: standing still), so a stopped car draws nothing.
 */
class FollowGlide(
    private val tangentHalfM: Double = 8.0,
    private val catchUpS: Double = 0.6,
    private val headingS: Double = 0.35,
    private val zoomS: Double = 0.8,
    private val blendS: Double = 0.35,
    private val maxAheadS: Double = 1.25,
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
    )

    private var target: Target? = null
    private var fixAtMs = 0L
    private var speed = 0.0

    // What is shown.
    private var along: Double? = null
    private var point: LngLat? = null
    private var puck: Double? = null
    private var zoom = 0.0
    private var pitch = 0.0
    private var lastMs: Long? = null
    private var last: Frame? = null

    /** The route direction at the shown position last frame, null when there is none to compare with. */
    private var lastTangent: Double? = null

    // Offsets from the target pose that blend away: east/north metres, camera bearing degrees.
    private var offE = 0.0
    private var offN = 0.0
    private var offCam = 0.0
    private var offPuck = 0.0

    /** True until a [rebase] seeds the glide from the camera on screen (a fresh follow, or after a hand on the map). */
    var needsSeed: Boolean = true
        private set

    fun reset() {
        target = null
        along = null
        point = null
        puck = null
        lastMs = null
        last = null
        lastTangent = null
        offE = 0.0
        offN = 0.0
        offCam = 0.0
        offPuck = 0.0
        needsSeed = true
    }

    /** A new fix at [nowMs] (the frame clock's time base). */
    fun onFix(t: Target, nowMs: Long) {
        val prev = target
        val shown = last?.pose?.center
        target = t
        fixAtMs = nowMs
        speed = t.speedMps.coerceAtLeast(0.0)
        if (prev == null) {
            zoom = t.zoom
            pitch = t.pitch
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
                    val (e, n) = metres(pointOn(t, t.along), shown)
                    offE = e
                    offN = n
                }
                puck?.let { offPuck = angleDelta(tangent(t, t.along), it) }
                lastTangent = null
            }
        } else if (prev == null || prev.onLine || point == null) {
            // Leaving the line: carry on from what is on screen.
            point = shown ?: t.position
            offE = 0.0
            offN = 0.0
            along = null
            lastTangent = null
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
        val p = puck ?: return
        offCam = angleDelta(cameraBearing(to, p), PoseSmoother.norm(cameraBearing(from, p) + offCam))
    }

    /** Standing still from now on (the stationary deadband holds the car): the position stops where it is heading. */
    fun hold(nowMs: Long) {
        val t = target ?: return
        target = if (t.onLine) t.copy(along = aheadAlong(t, nowMs)) else t.copy(position = aheadPoint(t, nowMs))
        fixAtMs = nowMs
        speed = 0.0
    }

    /**
     * Take what the camera shows now as the starting point: the follow starts or resumes (after a
     * pan, the overview, a pinch) from [live] and glides on from there. A zoom the user pinched to
     * is kept until the next fix brings its own (FollowCamera keeps the user's zoom offset).
     */
    fun rebase(live: CameraPose, nowMs: Long) {
        val t = target ?: return
        needsSeed = false
        val base = basePose(t, nowMs, advance = false)
        val (e, n) = metres(base.center, live.center)
        offE = e
        offN = n
        offCam = angleDelta(cameraBearing(t, base.puck), live.bearing)
        zoom = live.zoom
        pitch = live.pitch
        target = t.copy(zoom = live.zoom)
        if (puck == null) puck = base.puck
        lastMs = nowMs
        last = null
    }

    /** The frame for [nowMs], or null when nothing moved since the last one (or no fix yet). */
    fun frame(nowMs: Long): Frame? {
        val t = target ?: return null
        val dt = lastMs?.let { ((nowMs - it) / 1000.0).coerceIn(0.0, MAX_FRAME_S) } ?: 0.0
        lastMs = nowMs
        val base = basePose(t, nowMs, advance = true, dt = dt)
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
        val z = 1 - decay(dt, zoomS)
        zoom += (t.zoom - zoom) * z
        pitch += (t.pitch - pitch) * z
        if (abs(t.zoom - zoom) < 0.0005) zoom = t.zoom
        if (abs(t.pitch - pitch) < 0.01) pitch = t.pitch
        val p = puck ?: base.puck
        puck = p
        val center = shift(base.center, offE, offN)
        val cam = PoseSmoother.norm(cameraBearing(t, p) + offCam)
        val f = Frame(CameraPose(center, cam, zoom, pitch), p)
        val prev = last
        if (prev != null && same(prev, f)) return null
        last = f
        return f
    }

    private class Base(val center: LngLat, val puck: Double)

    /** The pose without blends; [advance] moves the shown position and heading on by [dt]. */
    private fun basePose(t: Target, nowMs: Long, advance: Boolean, dt: Double = 0.0): Base {
        if (t.onLine) {
            val goal = aheadAlong(t, nowMs)
            var s = along ?: goal
            if (advance) {
                val err = goal - s
                if (abs(err) > JUMP_M) {
                    s = goal
                } else {
                    var v = speedNow(t, nowMs) + err / catchUpS
                    // Never backwards on jitter or an overshoot; a big step back (a U-turn) is followed.
                    if (v < 0 && err > -BACK_M) v = 0.0
                    s += v * dt
                    if (err > 0 && s > goal && speedNow(t, nowMs) == 0.0) s = goal
                }
                s = s.coerceIn(0.0, t.cum.lastOrNull() ?: 0.0)
                along = s
                val tan = tangent(t, s)
                // A route back along the road it came by (a U-turn) turns its direction round in one
                // step at the turning point: the car (and the camera turning with it) swings round over
                // the blend instead of flipping in a single frame. Corners turn a few degrees a frame.
                lastTangent?.let { before ->
                    val d = angleDelta(before, tan)
                    if (abs(d) > FLIP_DEG) offPuck -= d
                }
                lastTangent = tan
                puck = PoseSmoother.norm(tan + offPuck)
            }
            return Base(pointOn(t, s), if (advance) puck!! else puck ?: tangent(t, s))
        }
        val goal = aheadPoint(t, nowMs)
        var here = point ?: goal
        if (advance) {
            val (e, n) = metres(here, goal)
            here = if (hypot(e, n) > JUMP_M) {
                goal
            } else {
                val v = speedNow(t, nowMs)
                val h = t.heading
                val ve = if (h != null) v * sin(h * PI / 180) else 0.0
                val vn = if (h != null) v * cos(h * PI / 180) else 0.0
                val c = (dt / catchUpS).coerceAtMost(1.0)
                shift(here, ve * dt * FEED_FORWARD + e * c, vn * dt * FEED_FORWARD + n * c)
            }
            point = here
            val h = t.heading
            val p = puck
            puck = when {
                h == null -> p ?: 0.0
                p == null -> h
                else -> PoseSmoother.norm(p + angleDelta(p, h) * (1 - decay(dt, headingS)))
            }
        }
        return Base(here, puck ?: t.heading ?: 0.0)
    }

    private fun cameraBearing(t: Target, puckBearing: Double): Double = if (t.northUp) 0.0 else puckBearing

    /** Seconds since the fix the position may still run on for. */
    private fun aheadS(t: Target, nowMs: Long): Double {
        val cap = maxAheadS * (t.intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS) / 1000.0)
        return ((nowMs - fixAtMs) / 1000.0).coerceIn(0.0, cap)
    }

    /** The speed the target moves at now: the fix's, until the run-on time is used up. */
    private fun speedNow(t: Target, nowMs: Long): Double {
        val cap = maxAheadS * (t.intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS) / 1000.0)
        return if ((nowMs - fixAtMs) / 1000.0 >= cap) 0.0 else speed
    }

    private fun aheadAlong(t: Target, nowMs: Long): Double =
        (t.along + speed * aheadS(t, nowMs)).coerceIn(0.0, t.cum.lastOrNull() ?: 0.0)

    private fun aheadPoint(t: Target, nowMs: Long): LngLat {
        val h = t.heading ?: return t.position
        val d = speed * aheadS(t, nowMs)
        return shift(t.position, d * sin(h * PI / 180), d * cos(h * PI / 180))
    }

    private fun pointOn(t: Target, s: Double): LngLat = pointAlong(t.line, t.cum, s).first

    /** The route's direction at [s]: from [tangentHalfM] before to [tangentHalfM] after, so a corner turns centred on it. */
    fun tangent(t: Target, s: Double): Double {
        val len = t.cum.lastOrNull() ?: 0.0
        val a = pointOn(t, (s - tangentHalfM).coerceIn(0.0, len))
        val b = pointOn(t, (s + tangentHalfM).coerceIn(0.0, len))
        return if (a == b) pointAlong(t.line, t.cum, s).second else bearing(a, b)
    }

    private fun same(a: Frame, b: Frame): Boolean {
        val (e, n) = metres(a.pose.center, b.pose.center)
        return abs(e) < 0.01 && abs(n) < 0.01 &&
            abs(angleDelta(a.pose.bearing, b.pose.bearing)) < 0.01 &&
            abs(angleDelta(a.puckBearing, b.puckBearing)) < 0.01 &&
            abs(a.pose.zoom - b.pose.zoom) < 0.0005 &&
            abs(a.pose.pitch - b.pose.pitch) < 0.01
    }

    companion object {
        /** A gap this big between what is shown and where the car is: jump (a reroute far off, a long outage). */
        const val JUMP_M = 120.0

        /** Going back along the route by more than this is followed (a U-turn); less is held. */
        const val BACK_M = 25.0

        /** The route's direction changing more than this from one frame to the next is a flip (a U-turn), not a corner. */
        const val FLIP_DEG = 60.0

        /** Whether the camera stays north-up: the compass toggle, or a mode whose map never turns (on foot). */
        fun northUp(compass: Boolean, mode: TravelMode): Boolean = compass || !mode.headingUp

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
