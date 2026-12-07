package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs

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
 *    (a parallel street, a car park), and when Ferrostar reports the car off
 *    the route nothing is snapped at all;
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
) {
    data class Snap(val along: Double, val point: LngLat, val bearing: Double, val offsetM: Double)

    private var along: Double? = null
    private var lastTimeMs: Long? = null
    private var lastSpeed = 0.0

    /** A fix that put the car more than the tolerance back along the route, waiting for a second one to agree. */
    private var backAt: Double? = null
    private var route: RouteLine? = null

    /** Along-route distance of the car last shown on the route. */
    val lastAlong: Double? get() = along

    fun reset() {
        along = null
        lastTimeMs = null
        lastSpeed = 0.0
        backAt = null
        route = null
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
     * @param offRoute Ferrostar reports a route deviation.
     * @return null when the car is not shown on the route (off it, or too far from it for this fix's accuracy).
     */
    fun snap(line: RouteLine, fix: Fix, measured: LngLat? = null, hint: Double? = null, offRoute: Boolean = false): Snap? {
        if (line !== route) {
            reset()
            route = line
        }
        if (offRoute) {
            along = null
            return null
        }
        val acc = fix.accuracyM?.takeIf { it > 0 } ?: DEFAULT_ACCURACY_M
        val prev = along
        val dt = lastTimeMs?.let { ((fix.timeMs - it) / 1000.0).coerceIn(0.0, MAX_PREDICT_S) } ?: 0.0
        val speed = fix.speedMps ?: lastSpeed
        val predicted = prev?.let { (it + speed * dt).coerceAtMost(line.length) }
        val tol = tolerance(acc)
        var raw = line.project(fix.position, predicted ?: hint, windowFor(tol, speed, dt)) ?: return null
        if (predicted != null && raw.along - predicted > tol && backPass(line, predicted, raw.along, fix, speed)) {
            // The nearest point is on the way back of a U-turn still ahead (the other carriageway across a
            // median): a fix pulled across does not throw the car there and back. Beside the road it is on.
            line.project(fix.position, predicted, tol)?.takeIf { it.offsetM <= tol }?.let { raw = it }
        }
        if (raw.offsetM > tol) return null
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

        /** How far from the route a vehicle's fix may be and still be drawn on it: 10 m + 2 × accuracy, 25–80 m (the defaults). */
        fun toleranceM(accuracyM: Double): Double = (10 + 2 * accuracyM).coerceIn(25.0, 80.0)

        private fun windowFor(tol: Double, speed: Double, dt: Double): Double = maxOf(RouteLine.DEFAULT_WINDOW_M, 3 * tol + speed * dt)
    }
}
