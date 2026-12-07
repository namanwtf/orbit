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
 *    tolerance. On foot ([reverseAfterM] set) a walker who has gone back more
 *    than that along the route is shown going back: walking has no usable
 *    course, and turning round is normal.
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
    private var route: RouteLine? = null

    /** Along-route distance of the car last shown on the route. */
    val lastAlong: Double? get() = along

    fun reset() {
        along = null
        lastTimeMs = null
        lastSpeed = 0.0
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
        val raw = line.project(fix.position, predicted ?: hint, windowFor(tol, speed, dt)) ?: return null
        if (raw.offsetM > tol) return null
        // Ferrostar's own snapped point, on the same pass of the route as the raw fix.
        val m = measured?.let { line.project(it, raw.along, MEASURED_WINDOW_M) }?.takeIf { abs(it.along - raw.along) <= tol }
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
            val course = fix.courseDeg
            val reversing = course != null && speed >= REVERSE_MIN_SPEED_MPS && abs(angleDelta(routeBearing, course)) > 100
            val walkedBack = reverseAfterM != null && prev - next > reverseAfterM
            if (!reversing && !walkedBack && prev - next <= tol) next = prev
        }
        next = next.coerceIn(0.0, line.length)
        along = next
        lastTimeMs = fix.timeMs
        // Without a Doppler speed, the progress since the last fix stands in for it.
        lastSpeed = fix.speedMps ?: if (prev != null && dt > 0) ((next - prev) / dt).coerceAtLeast(0.0) else lastSpeed
        return Snap(next, line.pointAt(next), line.bearingAt(next), raw.offsetM)
    }

    /** How far from the route a fix with [accuracyM] may be and still be drawn on it. */
    fun tolerance(accuracyM: Double): Double = (toleranceBaseM + tolerancePerAccuracy * accuracyM).coerceIn(minToleranceM, maxToleranceM)

    /** Forget the position after the car was shown off the route; the next snap searches afresh near Ferrostar's progress. */
    fun lose() {
        along = null
    }

    companion object {
        private const val DEFAULT_ACCURACY_M = 20.0
        private const val MAX_PREDICT_S = 2.0
        private const val MIN_WEIGHT = 0.15
        private const val MEASURED_WINDOW_M = 80.0
        private const val REVERSE_MIN_SPEED_MPS = 1.5

        /** How far from the route a vehicle's fix may be and still be drawn on it: 10 m + 2 × accuracy, 25–80 m (the defaults). */
        fun toleranceM(accuracyM: Double): Double = (10 + 2 * accuracyM).coerceIn(25.0, 80.0)

        private fun windowFor(tol: Double, speed: Double, dt: Double): Double = maxOf(RouteLine.DEFAULT_WINDOW_M, 3 * tol + speed * dt)
    }
}
