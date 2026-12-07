package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The displayed car on the route while navigating.
 *
 * Ferrostar snaps every fix to the current step for its own progress (step
 * advance, distances, spoken prompts); that is not changed. This decides what
 * the *map* shows, consistently with it:
 *
 *  - the measurement is Ferrostar's snapped position, re-projected onto the
 *    route geometry (near the previous position, so a road driven twice is not
 *    confused), giving an along-route distance in the camera's units;
 *  - the fix is only snapped when it lies within a lateral tolerance that
 *    grows with its accuracy ([toleranceM]); farther away the raw fix is shown
 *    (a parallel street, a car park), and when the car is judged off the route
 *    (nav/OffRouteJudge) nothing is snapped at all;
 *  - the car changes between the line and the raw fix with hysteresis, so a
 *    service road 15–40 m beside the route, about as far as the tolerance,
 *    does not throw it from one to the other and back each second. On the
 *    line, a car moving the way the route goes ([besideM]: as far as guidance
 *    keeps it on the route) stays on it; one crossing away from it leaves on
 *    the second fix beyond the tolerance in three, at once beyond it by a
 *    margin ([leaveMarginM]), so an exit still shows within a fix or two. Off
 *    the line, coming back needs the car clearly on the route: the fix within
 *    the tolerance and the smoothed sideways offset of the last fixes within
 *    [RETURN_M] (one 15 m fix on a service road 30 m away is noise, not the
 *    car back on the route). Off the line but moving along the route beside
 *    it, the car is drawn at that smoothed offset from the route ([beside]):
 *    steady on the service road, not jumping about with each fix's error;
 *  - fixes with a good accuracy are taken as they are; poorer ones (urban
 *    canyons) are blended with the position predicted from the last one and
 *    the speed, weighted by accuracy, so a 60 m fix nudges the car instead of
 *    throwing it around;
 *  - the car does not slide backwards on jitter: going back along the route
 *    needs a course pointing back (a U-turn) or a move larger than the
 *    tolerance on two fixes in a row (one fix at a sharp bend can lie nearer
 *    the road before it than the road the car is on). On foot ([reverseAfterM] set) a walker who has gone back more
 *    than that along the route is shown going back: walking has no usable
 *    course, and turning round is normal;
 *  - a fix pulled across a median, nearer the way back of a U-turn still
 *    ahead than the road the car is on, is not taken onto the way back
 *    unless the car's course runs that way.
 *
 * The defaults are a vehicle's. A walker uses a narrower lateral tolerance
 * ([PositioningProfile]): pavements and parallel paths lie closer together
 * than parallel roads.
 */
class RouteSnapper(
    private val goodAccuracyM: Double = 15.0,
    private val toleranceBaseM: Double = 10.0,
    private val tolerancePerAccuracy: Double = 2.0,
    private val minToleranceM: Double = 25.0,
    private val maxToleranceM: Double = 80.0,
    /** Going back along the route by more than this is shown as it is (on foot); null: only a U-turn or a big move. */
    private val reverseAfterM: Double? = null,
    /**
     * A car on the line moving the way the route goes stays on it up to this far beside it: guidance's
     * own corridor for a car moving along the route (nav/OffRouteJudge, 50 m × 1.5 by car); null: never
     * beyond the tolerance.
     */
    private val besideM: Double? = BESIDE_M,
) {
    data class Snap(val along: Double, val point: LngLat, val bearing: Double, val offsetM: Double)

    private var along: Double? = null
    private var lastTimeMs: Long? = null
    private var lastSpeed = 0.0

    /** A fix that put the car more than the tolerance back along the route, waiting for a second one to agree. */
    private var backAt: Double? = null
    private var route: RouteLine? = null

    /** The car was last shown off the line (true), on it (false), or not yet on this route (null). */
    private var off: Boolean? = null

    /** The last three fixes on the line: bit set for one beyond the tolerance crossing away from the route (bit 0 the latest). */
    private var outside = 0

    /** The fixes' sideways offset from the route (m, right of it positive), smoothed over the last few ([LATERAL_WEIGHT]). */
    private var lateral: Double? = null

    /**
     * After a [snap] that left the car off the line: where to draw it when it moves along the route
     * beside it (a service road), at the smoothed sideways offset of the last fixes from the route's
     * nearest point; null to draw the fix as it is (crossing away, slow, off the route, too far).
     */
    var beside: LngLat? = null
        private set

    /** Along-route distance of the car last shown on the route. */
    val lastAlong: Double? get() = along

    fun reset() {
        along = null
        lastTimeMs = null
        lastSpeed = 0.0
        backAt = null
        route = null
        off = null
        outside = 0
        lateral = null
    }

    /** Keep the clock moving while the car is held still, so the next prediction does not extrapolate the stop. */
    fun touch(timeMs: Long) {
        lastTimeMs = timeMs
        lastSpeed = 0.0
    }

    /**
     * Snap [fix] onto [line].
     *
     * @param measured Ferrostar's snapped position for this fix, when navigating with Ferrostar.
     * @param hint Ferrostar's along-route progress (m), used to find the right pass of the route on the first fix.
     * @param offRoute the car is judged off the route (Ferrostar finds it off and nav/OffRouteJudge agrees).
     * @return null when the car is not shown on the route (off it, or too far from it for this fix's accuracy).
     */
    fun snap(line: RouteLine, fix: Fix, measured: LngLat? = null, hint: Double? = null, offRoute: Boolean = false): Snap? {
        if (line !== route) {
            reset()
            route = line
        }
        beside = null
        if (offRoute) {
            along = null
            shownOff()
            return null
        }
        val acc = fix.accuracyM?.takeIf { it > 0 } ?: DEFAULT_ACCURACY_M
        val prev = along
        val dt = lastTimeMs?.let { ((fix.timeMs - it) / 1000.0).coerceIn(0.0, MAX_PREDICT_S) } ?: 0.0
        val speed = fix.speedMps ?: lastSpeed
        val predicted = prev?.let { (it + speed * dt).coerceAtMost(line.length) }
        val tol = tolerance(acc)
        var raw = line.project(fix.position, predicted ?: hint, windowFor(tol, speed, dt)) ?: run {
            shownOff()
            return null
        }
        if (predicted != null && raw.along - predicted > tol && backPass(line, predicted, raw.along, fix, speed)) {
            // The nearest point is on the way back of a U-turn still ahead (the other carriageway across a
            // median): a fix pulled across does not throw the car there and back. Beside the road it is on.
            line.project(fix.position, predicted, tol)?.takeIf { it.offsetM <= tol }?.let { raw = it }
        }
        if (!onLine(line, raw, fix, acc, tol, speed)) {
            beside = besidePoint(line, raw, fix, speed)
            return null
        }
        // Ferrostar's own snapped point, on the same pass of the route as the raw fix. Ferrostar snaps
        // to its current step only: a step it moved on to a little before a bend puts that point on the
        // bend itself, and a step it has not left yet holds it there after; such a point, farther from
        // the fix than the fix's accuracy, is not taken (the car would jump ahead into the bend and back).
        // Near a sharp bend the fix can instead lie nearer the road on the other side of it than the one
        // the car is on: then Ferrostar's point, the one that carries on from where the car was, is taken.
        val agree = minOf(tol, maxOf(acc, MEASURED_AGREE_M))
        val m = measured?.let { line.project(it, raw.along, MEASURED_WINDOW_M) }?.takeIf {
            abs(it.along - raw.along) <= agree ||
                (predicted != null && abs(it.along - predicted) + agree < abs(raw.along - predicted))
        }
        val measuredAlong = m?.along ?: raw.along
        // No accuracy at all (simulation): nothing to weigh by, take Ferrostar's position as it is.
        val trusted = fix.accuracyM == null || acc <= goodAccuracyM
        var next = if (fix.estimated || prev == null || predicted == null || trusted) {
            measuredAlong
        } else {
            val w = ((goodAccuracyM / acc) * (goodAccuracyM / acc)).coerceIn(MIN_WEIGHT, 1.0)
            predicted + w * (measuredAlong - predicted)
        }
        if (prev != null && next < prev) {
            val routeBearing = line.bearingAt(prev)
            // The road leading up to the car as well: just past a sharp bend the road ahead runs back
            // across the course the car came in on, which is not the car turning round.
            val roadIn = line.bearingAt((prev - RouteLine.LOOK_AHEAD_M).coerceAtLeast(0.0))
            val course = fix.courseDeg
            val reversing = course != null && speed >= REVERSE_MIN_SPEED_MPS &&
                abs(angleDelta(routeBearing, course)) > 100 && abs(angleDelta(roadIn, course)) > 100
            val walkedBack = reverseAfterM != null && prev - next > reverseAfterM
            if (!reversing && !walkedBack) {
                if (prev - next <= tol) {
                    next = prev
                    backAt = null
                } else {
                    // Far back: followed once a second fix agrees, so a single stray one does not throw the car back.
                    val first = backAt
                    backAt = next
                    if (first == null || abs(next - first) > tol + speed * dt) next = prev else backAt = null
                }
            } else {
                backAt = null
            }
        } else {
            backAt = null
        }
        next = next.coerceIn(0.0, line.length)
        along = next
        lastTimeMs = fix.timeMs
        // Without a Doppler speed, the progress since the last fix stands in for it.
        lastSpeed = fix.speedMps ?: if (prev != null && dt > 0) ((next - prev) / dt).coerceAtLeast(0.0) else lastSpeed
        return Snap(next, line.pointAt(next), line.bearingAt(next), raw.offsetM)
    }

    /** The car is shown off the line from this fix on. */
    private fun shownOff() {
        off = true
        outside = 0
    }

    /**
     * Is the car shown on the line for this fix, [raw] being its nearest point on the route? Hysteresis
     * between the line and the raw fix (see the class comment): updates [off] and [outside].
     */
    private fun onLine(line: RouteLine, raw: Projection, fix: Fix, acc: Double, tol: Double, speed: Double): Boolean {
        val d = raw.offsetM
        val wasOff = off
        // Left of the route negative: a fix either side of the line averages out to the line.
        val signed = if (angleDelta(line.bearingAt(raw.along, 0.0), bearing(raw.point, fix.position)) < 0) -d else d
        val smooth = lateral?.let { it + LATERAL_WEIGHT * (signed - it) } ?: signed
        lateral = smooth
        // On the line, beyond the tolerance and not moving along the route: crossing away from it.
        val away = wasOff == false && d > tol && !(besideM != null && d <= besideM && movesAlong(line, raw.along, fix, speed))
        val seen = ((outside shl 1) or (if (away) 1 else 0)) and WINDOW_MASK
        val on = when {
            // The first fix on this route: the tolerance alone.
            wasOff == null -> d <= tol
            // Back onto the line only clearly on the route.
            wasOff -> d <= tol && abs(smooth) <= RETURN_M
            !away -> true
            d > tol + leaveMarginM(acc) -> false
            // On the second such fix of three.
            else -> Integer.bitCount(seen) < 2
        }
        if (!on) {
            shownOff()
            return false
        }
        outside = seen
        off = false
        return true
    }

    /** [besideM] from the route at most, moving along it: the route's nearest point moved sideways by the smoothed offset. */
    private fun besidePoint(line: RouteLine, raw: Projection, fix: Fix, speed: Double): LngLat? {
        val keep = besideM ?: return null
        val l = lateral ?: return null
        if (abs(l) > keep || raw.offsetM > keep || !movesAlong(line, raw.along, fix, speed)) return null
        val b = (line.bearingAt(raw.along, 0.0) + 90) * PI / 180
        val p = raw.point
        return LngLat(p.lon + l * sin(b) / (M_PER_DEG * cos(p.lat * PI / 180)), p.lat + l * cos(b) / M_PER_DEG)
    }

    /** The fix's course, moving and trusted, runs the way the route goes at [at] ([ALONG_DEG]). */
    private fun movesAlong(line: RouteLine, at: Double, fix: Fix, speed: Double): Boolean {
        val course = fix.courseDeg ?: return false
        if (speed < ALONG_MIN_SPEED_MPS) return false
        if ((fix.courseAccuracyDeg ?: 0.0) > ALONG_MAX_COURSE_ACC_DEG) return false
        return abs(angleDelta(line.bearingAt(at), course)) <= ALONG_DEG
    }

    /**
     * Does the route at [ahead] run back against where the car is ([at]): the other pass of a U-turn,
     * with the fix's course (moving) not going that way? A car really on it, having turned early, has
     * a course along it and is taken there.
     */
    private fun backPass(line: RouteLine, at: Double, ahead: Double, fix: Fix, speed: Double): Boolean {
        val there = line.bearingAt(ahead)
        if (abs(angleDelta(line.bearingAt(at), there)) <= BACK_PASS_DEG) return false
        val course = fix.courseDeg ?: return true
        return speed < REVERSE_MIN_SPEED_MPS || abs(angleDelta(there, course)) > 90
    }

    /** How far from the route a fix with [accuracyM] may be and still be drawn on it. */
    fun tolerance(accuracyM: Double): Double = (toleranceBaseM + tolerancePerAccuracy * accuracyM).coerceIn(minToleranceM, maxToleranceM)

    /** How far beyond the tolerance a fix takes the car off the line at once: its accuracy, at least 10 m. */
    fun leaveMarginM(accuracyM: Double): Double = maxOf(MIN_LEAVE_MARGIN_M, accuracyM)

    /** Forget the position after the car was shown off the route; the next snap searches afresh near Ferrostar's progress. */
    fun lose() {
        along = null
        backAt = null
    }

    companion object {
        private const val DEFAULT_ACCURACY_M = 20.0
        private const val MAX_PREDICT_S = 2.0
        private const val MIN_WEIGHT = 0.15
        private const val MEASURED_WINDOW_M = 80.0

        /** Ferrostar's snapped point is taken when it lies within the fix's accuracy (at least this) of the fix along the route. */
        private const val MEASURED_AGREE_M = 10.0
        private const val REVERSE_MIN_SPEED_MPS = 1.5

        /** The route ahead turned more than this from the route at the car runs back along it (a U-turn). */
        private const val BACK_PASS_DEG = 120.0

        /** A car's [besideM]: OffRouteJudge's corridor by car (50 m) widened for a car moving along the route (× 1.5). */
        const val BESIDE_M = 75.0

        /** Off the line, the car comes back onto it once its smoothed sideways offset is within this (m). */
        const val RETURN_M = 12.0

        /** Each fix's share of the smoothed sideways offset: about the last four fixes. */
        private const val LATERAL_WEIGHT = 0.25

        /** Course and route within this of each other (degrees): moving along the route, not crossing away from it (an exit). */
        const val ALONG_DEG = 12.0

        /** Below this speed the course says nothing (as OffRouteJudge.MIN_COURSE_SPEED_MPS). */
        private const val ALONG_MIN_SPEED_MPS = 4.0

        /** A course less certain than this (degrees) says nothing. */
        private const val ALONG_MAX_COURSE_ACC_DEG = 20.0

        private const val MIN_LEAVE_MARGIN_M = 10.0

        /** Metres per degree of latitude on the sphere `haversine` uses. */
        private const val M_PER_DEG = 6_371_008.8 * PI / 180
        private const val WINDOW_MASK = 0b111

        /** How far from the route a vehicle's fix may be and still be drawn on it: 10 m + 2 × accuracy, 25–80 m (the defaults). */
        fun toleranceM(accuracyM: Double): Double = (10 + 2 * accuracyM).coerceIn(25.0, 80.0)

        private fun windowFor(tol: Double, speed: Double, dt: Double): Double = maxOf(RouteLine.DEFAULT_WINDOW_M, 3 * tol + speed * dt)
    }
}
